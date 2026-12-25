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
