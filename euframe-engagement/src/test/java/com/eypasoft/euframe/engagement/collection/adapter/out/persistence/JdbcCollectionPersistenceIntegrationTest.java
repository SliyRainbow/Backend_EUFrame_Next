package com.eypasoft.euframe.engagement.collection.adapter.out.persistence;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcCollectionPersistenceIntegrationTest {
    private static final long ARTICLE_ID = 9_500_001L;
    private static final long USER_ID = 9_500_101L;
    private static final long OTHER_ARTICLE_ID = 9_500_002L;
    private static final long OTHER_USER_ID = 9_500_102L;

    private JdbcTemplate jdbc;
    private JdbcCollectionPersistenceAdapter persistence;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        persistence = new JdbcCollectionPersistenceAdapter(new NamedParameterJdbcTemplate(dataSource));
        cleanup();
        user(USER_ID);
        user(OTHER_USER_ID);
        article(ARTICLE_ID);
        article(OTHER_ARTICLE_ID);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void visibilityIsPrivateByDefaultAndChangingItPreservesFavoritesAndOtherOwners() {
        assertThat(persistence.defaultVisibility(USER_ID)).isEqualTo(CollectionVisibility.PRIVATE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM collection.user_collection WHERE owner_id = ?", Integer.class, USER_ID)).isZero();
        persistence.setDefaultVisibility(USER_ID, CollectionVisibility.PUBLIC);
        persistence.addToDefaultCollection(ARTICLE_ID, USER_ID);
        persistence.addToDefaultCollection(OTHER_ARTICLE_ID, OTHER_USER_ID);
        assertThat(persistence.defaultVisibility(USER_ID)).isEqualTo(CollectionVisibility.PUBLIC);
        assertThat(persistence.defaultVisibility(OTHER_USER_ID)).isEqualTo(CollectionVisibility.PRIVATE);
        persistence.setDefaultVisibility(USER_ID, CollectionVisibility.PRIVATE);
        assertThat(persistence.defaultVisibility(USER_ID)).isEqualTo(CollectionVisibility.PRIVATE);
        assertThat(persistence.isInDefaultCollection(ARTICLE_ID, USER_ID)).isTrue();
        assertThat(favoriteCount()).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM collection.user_collection WHERE owner_id = ? AND is_default",
                Integer.class, USER_ID)).isEqualTo(1);
    }

    @Test
    void createsOneDefaultCollectionAndKeepsFavoriteCountIdempotent() {
        assertTrue(persistence.addToDefaultCollection(ARTICLE_ID, USER_ID));
        assertFalse(persistence.addToDefaultCollection(ARTICLE_ID, USER_ID));
        assertTrue(persistence.isInDefaultCollection(ARTICLE_ID, USER_ID));
        assertEquals(1L, favoriteCount());
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM collection.user_collection WHERE owner_id = ? AND is_default",
                Integer.class, USER_ID
        ));

        assertTrue(persistence.removeFromDefaultCollection(ARTICLE_ID, USER_ID));
        assertFalse(persistence.removeFromDefaultCollection(ARTICLE_ID, USER_ID));
        assertFalse(persistence.isInDefaultCollection(ARTICLE_ID, USER_ID));
        assertEquals(0L, favoriteCount());
    }

    @Test
    void firstFavoriteRepairsAMissingStatisticsRowAndStillReportsTheChange() {
        jdbc.update("DELETE FROM content.article_stat WHERE article_id = ?", ARTICLE_ID);
        assertTrue(persistence.addToDefaultCollection(ARTICLE_ID, USER_ID));
        assertEquals(1, favoriteCount());
        assertFalse(persistence.addToDefaultCollection(ARTICLE_ID, USER_ID));
        assertEquals(1, favoriteCount());
    }

    @Test
    void listsWhatAUserCollectedMostRecentlyAcrossAllTheirCollections() {
        long favourites = collection(USER_ID, "默认收藏夹", true);
        long reading = collection(USER_ID, "稍后再读", false);
        long someoneElse = collection(OTHER_USER_ID, "默认收藏夹", true);
        collect(favourites, ARTICLE_ID, "2026-09-01T00:00:00Z");
        collect(favourites, OTHER_ARTICLE_ID, "2026-09-02T00:00:00Z");
        // 同一作品又进了另一个收藏夹：按最近那一次算，只出现一次
        collect(reading, ARTICLE_ID, "2026-09-03T00:00:00Z");
        collect(someoneElse, OTHER_ARTICLE_ID, "2026-09-04T00:00:00Z");

        assertThat(persistence.findRecentlyCollected(USER_ID, 10))
                .extracting(collected -> collected.articleId(), collected -> collected.collectedAt())
                .containsExactly(
                        tuple(ARTICLE_ID, Instant.parse("2026-09-03T00:00:00Z")),
                        tuple(OTHER_ARTICLE_ID, Instant.parse("2026-09-02T00:00:00Z")));
        assertThat(persistence.findRecentlyCollected(USER_ID, 1))
                .extracting(collected -> collected.articleId()).containsExactly(ARTICLE_ID);
    }

    @Test
    void customFolderCrudDuplicateNameGuardAndMultiFolderFavoriteCountDeduplication() {
        long defaultId = persistence.ensureDefaultCollection(USER_ID);
        var music = persistence.createFolder(USER_ID, "Music Picks", "Curated tracks", CollectionVisibility.PUBLIC);
        var privateRef = persistence.createFolder(USER_ID, "Reference Art", null, CollectionVisibility.PRIVATE);

        assertThat(music.isDefault()).isFalse();
        assertThat(music.visibility()).isEqualTo(CollectionVisibility.PUBLIC);
        assertThat(persistence.listFolders(USER_ID, false))
                .extracting(f -> f.id(), f -> f.isDefault(), f -> f.visibility())
                .containsExactly(
                        tuple(defaultId, true, CollectionVisibility.PRIVATE),
                        tuple(music.id(), false, CollectionVisibility.PUBLIC),
                        tuple(privateRef.id(), false, CollectionVisibility.PRIVATE)
                );
        assertThat(persistence.listFolders(USER_ID, true))
                .extracting(f -> f.id())
                .containsExactly(music.id());

        // Case-insensitive duplicate name per user is rejected by uk_user_collection_name
        org.junit.jupiter.api.Assertions.assertThrows(
                org.springframework.dao.DuplicateKeyException.class,
                () -> persistence.createFolder(USER_ID, "music picks", null, CollectionVisibility.PRIVATE)
        );
        // Another user may reuse the same folder name
        var otherUserMusic = persistence.createFolder(OTHER_USER_ID, "Music Picks", null, CollectionVisibility.PUBLIC);
        assertThat(otherUserMusic.name()).isEqualTo("Music Picks");

        // Multi-folder add increments favorite_count only once
        assertTrue(persistence.addToDefaultCollection(ARTICLE_ID, USER_ID));
        assertEquals(1L, favoriteCount());
        assertTrue(persistence.addArticleToCollection(music.id(), ARTICLE_ID, USER_ID));
        assertFalse(persistence.addArticleToCollection(music.id(), ARTICLE_ID, USER_ID));
        assertEquals(1L, favoriteCount());
        assertTrue(persistence.addArticleToCollection(privateRef.id(), ARTICLE_ID, USER_ID));
        assertEquals(1L, favoriteCount());
        assertThat(persistence.findArticleCollectionIds(USER_ID, ARTICLE_ID))
                .containsExactly(defaultId, music.id(), privateRef.id());

        // Removing from default while still in custom folders keeps favorite_count at 1
        assertTrue(persistence.removeFromDefaultCollection(ARTICLE_ID, USER_ID));
        assertEquals(1L, favoriteCount());
        assertThat(persistence.findArticleCollectionIds(USER_ID, ARTICLE_ID))
                .containsExactly(music.id(), privateRef.id());

        // Deleting a custom folder does not decrement favorite_count while article remains in another folder
        assertThat(persistence.deleteCustomFolder(USER_ID, music.id())).containsExactly(ARTICLE_ID);
        assertEquals(1L, favoriteCount());
        assertThat(persistence.findArticleCollectionIds(USER_ID, ARTICLE_ID))
                .containsExactly(privateRef.id());

        // Deleting the last folder containing the article decrements favorite_count to 0
        assertThat(persistence.deleteCustomFolder(USER_ID, privateRef.id())).containsExactly(ARTICLE_ID);
        assertEquals(0L, favoriteCount());
        assertThat(persistence.findArticleCollectionIds(USER_ID, ARTICLE_ID)).isEmpty();

        // Attempting to delete the default folder leaves it intact
        assertThat(persistence.deleteCustomFolder(USER_ID, defaultId)).isEmpty();
        assertThat(persistence.findOwnedFolder(USER_ID, defaultId)).isPresent();

        // Renaming and changing visibility independently works
        var updated = persistence.updateFolder(USER_ID, defaultId, "我的默认收藏", "更新简介", CollectionVisibility.PUBLIC).orElseThrow();
        assertThat(updated.name()).isEqualTo("我的默认收藏");
        assertThat(updated.description()).isEqualTo("更新简介");
        assertThat(updated.visibility()).isEqualTo(CollectionVisibility.PUBLIC);
        assertThat(updated.isDefault()).isTrue();
    }

    @Test
    void ensureDefaultCollectionIsIdempotentWithoutUpdatingExistingRow() {
        long firstId = persistence.ensureDefaultCollection(USER_ID);
        String beforeTuple = jdbc.queryForObject(
                "SELECT ctid::text || ':' || xmin::text FROM collection.user_collection WHERE id = ?",
                String.class, firstId
        );

        long secondId = persistence.ensureDefaultCollection(USER_ID);
        String afterTuple = jdbc.queryForObject(
                "SELECT ctid::text || ':' || xmin::text FROM collection.user_collection WHERE id = ?",
                String.class, firstId
        );

        assertThat(secondId).isEqualTo(firstId);
        assertThat(afterTuple).isEqualTo(beforeTuple);
    }

    @Test
    void concurrentEnsureDefaultCollectionCallsSucceedWithoutUniqueConstraintViolations() throws Exception {
        int rounds = 40;
        int concurrency = 8;
        var executor = Executors.newFixedThreadPool(concurrency);
        try {
            for (int round = 0; round < rounds; round++) {
                jdbc.update("DELETE FROM collection.user_collection WHERE owner_id = ?", USER_ID);
                CountDownLatch ready = new CountDownLatch(concurrency);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Long>> futures = new ArrayList<>();
                for (int i = 0; i < concurrency; i++) {
                    Callable<Long> task = () -> {
                        ready.countDown();
                        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                        return persistence.ensureDefaultCollection(USER_ID);
                    };
                    futures.add(executor.submit(task));
                }
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                start.countDown();

                Long expectedId = null;
                for (Future<Long> future : futures) {
                    long id = future.get(20, TimeUnit.SECONDS);
                    assertThat(id).isPositive();
                    if (expectedId == null) {
                        expectedId = id;
                    } else {
                        assertThat(id).isEqualTo(expectedId);
                    }
                }
                assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM collection.user_collection WHERE owner_id = ? AND is_default",
                        Integer.class, USER_ID)).isEqualTo(1);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentSetDefaultVisibilityAndEnsureDefaultCollectionSucceedWithoutConflicts() throws Exception {
        int rounds = 20;
        int concurrency = 8;
        var executor = Executors.newFixedThreadPool(concurrency);
        try {
            for (int round = 0; round < rounds; round++) {
                jdbc.update("DELETE FROM collection.user_collection WHERE owner_id = ?", USER_ID);
                CountDownLatch ready = new CountDownLatch(concurrency);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Void>> futures = new ArrayList<>();
                for (int i = 0; i < concurrency; i++) {
                    final boolean updateVisibility = i % 2 == 0;
                    Callable<Void> task = () -> {
                        ready.countDown();
                        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                        if (updateVisibility) {
                            persistence.setDefaultVisibility(USER_ID, CollectionVisibility.PUBLIC);
                        } else {
                            assertThat(persistence.ensureDefaultCollection(USER_ID)).isPositive();
                        }
                        return null;
                    };
                    futures.add(executor.submit(task));
                }
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                start.countDown();

                for (Future<Void> future : futures) {
                    future.get(20, TimeUnit.SECONDS);
                }
                assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM collection.user_collection WHERE owner_id = ? AND is_default",
                        Integer.class, USER_ID)).isEqualTo(1);
                assertThat(persistence.defaultVisibility(USER_ID)).isEqualTo(CollectionVisibility.PUBLIC);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private void user(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "collection-user-" + id);
    }

    private void article(long id) {
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, published_at
                ) VALUES (?, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Collection integration', '', CURRENT_TIMESTAMP)
                """, id, USER_ID);
        jdbc.update("INSERT INTO content.literature_article (article_id) VALUES (?)", id);
        jdbc.update("INSERT INTO content.article_stat (article_id) VALUES (?)", id);
    }

    private long collection(long ownerId, String name, boolean isDefault) {
        return jdbc.queryForObject("""
                INSERT INTO collection.user_collection (owner_id, name, visibility, is_default)
                VALUES (?, ?, 'PRIVATE', ?) RETURNING id
                """, Long.class, ownerId, name, isDefault);
    }

    private void collect(long collectionId, long articleId, String at) {
        jdbc.update("""
                INSERT INTO collection.collection_article (collection_id, article_id, added_by, created_at)
                SELECT ?, ?, owner_id, ? FROM collection.user_collection WHERE id = ?
                """, collectionId, articleId, Timestamp.from(Instant.parse(at)), collectionId);
    }

    private long favoriteCount() {
        return jdbc.queryForObject(
                "SELECT favorite_count FROM content.article_stat WHERE article_id = ?",
                Long.class, ARTICLE_ID
        );
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id IN (?, ?)", ARTICLE_ID, OTHER_ARTICLE_ID);
        jdbc.update("DELETE FROM collection.user_collection WHERE owner_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", USER_ID, OTHER_USER_ID);
    }
}
