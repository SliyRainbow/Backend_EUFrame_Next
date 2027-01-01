package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.ContentPolicyTestFixture;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcCollectionSearchAndMetricsIntegrationTest {
    private static final long OWNER_ID = 9_610_001L;
    private static final long VISITOR_ID = 9_610_002L;
    private static final long ARTICLE_ONE = 9_610_101L;
    private static final long ARTICLE_TWO = 9_610_102L;
    private static final long ARTICLE_THREE = 9_610_103L;

    private JdbcTemplate jdbc;
    private JdbcContentSearchReader search;
    private JdbcContentMetricsReader metrics;
    private long publicFolderA;
    private long publicFolderB;
    private long privateFolder;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        var named = new NamedParameterJdbcTemplate(dataSource);
        search = new JdbcContentSearchReader(named, ContentPolicyTestFixture.allowingReads());
        metrics = new JdbcContentMetricsReader(named);
        cleanup();

        user(OWNER_ID);
        user(VISITOR_ID);
        article(ARTICLE_ONE, "Work One");
        article(ARTICLE_TWO, "Work Two");
        article(ARTICLE_THREE, "Work Three");

        publicFolderA = folder(OWNER_ID, "Public A", "PUBLIC", false);
        publicFolderB = folder(OWNER_ID, "Public B", "PUBLIC", false);
        privateFolder = folder(OWNER_ID, "Private Ref", "PRIVATE", true);

        // ARTICLE_ONE is in both publicFolderA (older) and publicFolderB (newest)
        collect(publicFolderA, ARTICLE_ONE, "2026-09-01T00:00:00Z");
        collect(publicFolderA, ARTICLE_TWO, "2026-09-02T00:00:00Z");
        collect(publicFolderB, ARTICLE_ONE, "2026-09-04T00:00:00Z");
        // ARTICLE_THREE is only in privateFolder; ARTICLE_ONE is also in privateFolder
        collect(privateFolder, ARTICLE_THREE, "2026-09-03T00:00:00Z");
        collect(privateFolder, ARTICLE_ONE, "2026-09-05T00:00:00Z");
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void findFavoritesDeduplicatesAcrossFoldersFiltersByCollectionIdAndEnforcesVisibility() {
        // Non-owner listing all folders sees deduplicated public items ordered by latest collected_at
        var visitorAll = search.findFavorites(OWNER_ID, VISITOR_ID, null, new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(visitorAll.totalElements()).isEqualTo(2);
        assertThat(visitorAll.content()).extracting(row -> row.id()).containsExactly(ARTICLE_ONE, ARTICLE_TWO);

        // Non-owner filtering by publicFolderA sees only items in publicFolderA
        var visitorFolderA = search.findFavorites(OWNER_ID, VISITOR_ID, publicFolderA, new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(visitorFolderA.totalElements()).isEqualTo(2);
        assertThat(visitorFolderA.content()).extracting(row -> row.id()).containsExactly(ARTICLE_TWO, ARTICLE_ONE);

        // Non-owner filtering by privateFolder sees nothing
        var visitorPrivate = search.findFavorites(OWNER_ID, VISITOR_ID, privateFolder, new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(visitorPrivate.totalElements()).isZero();
        assertThat(visitorPrivate.content()).isEmpty();

        // Owner listing all folders sees all 3 distinct works deduplicated, ordered by max collected_at
        var ownerAll = search.findFavorites(OWNER_ID, OWNER_ID, null, new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(ownerAll.totalElements()).isEqualTo(3);
        assertThat(ownerAll.content()).extracting(row -> row.id()).containsExactly(ARTICLE_ONE, ARTICLE_THREE, ARTICLE_TWO);

        // Owner filtering by privateFolder sees its items
        var ownerPrivate = search.findFavorites(OWNER_ID, OWNER_ID, privateFolder, new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(ownerPrivate.totalElements()).isEqualTo(2);
        assertThat(ownerPrivate.content()).extracting(row -> row.id()).containsExactly(ARTICLE_ONE, ARTICLE_THREE);
    }

    @Test
    void findFavoritesFiltersByTypeKeywordTitleTagAndCombinedCriteria() {
        long videoWork = 9_610_104L;
        long musicWork = 9_610_105L;
        long tagId = 9_610_201L;
        long percentTagId = 9_610_202L;
        try {
            article(videoWork, "Starlight Melody PV", ArticleType.VIDEO);
            article(musicWork, "Nightfall Piano Suite", ArticleType.MUSIC);
            jdbc.update("INSERT INTO content.tag (id, name, normalized_name) VALUES (?, ?, ?)",
                    tagId, "Orchestral", "orchestral");
            jdbc.update("INSERT INTO content.tag (id, name, normalized_name) VALUES (?, ?, ?)",
                    percentTagId, "100%_Live", "100%_live");
            jdbc.update("INSERT INTO content.article_tag (article_id, tag_id, position) VALUES (?, ?, 0)",
                    musicWork, tagId);
            jdbc.update("INSERT INTO content.article_tag (article_id, tag_id, position) VALUES (?, ?, 1)",
                    musicWork, percentTagId);

            collect(publicFolderA, videoWork, "2026-09-06T00:00:00Z");
            collect(publicFolderB, musicWork, "2026-09-07T00:00:00Z");
            collect(privateFolder, videoWork, "2026-09-08T00:00:00Z");

            // Type filter alone
            var videosOnly = search.findFavorites(OWNER_ID, VISITOR_ID, null, ArticleType.VIDEO, null,
                    new PageWindow(0, 20), ContentRating.GENERAL);
            assertThat(videosOnly.totalElements()).isEqualTo(1);
            assertThat(videosOnly.content()).extracting(row -> row.id()).containsExactly(videoWork);

            // Keyword matches title case-insensitively
            var titleMatch = search.findFavorites(OWNER_ID, VISITOR_ID, null, null, "melody",
                    new PageWindow(0, 20), ContentRating.GENERAL);
            assertThat(titleMatch.totalElements()).isEqualTo(1);
            assertThat(titleMatch.content()).extracting(row -> row.id()).containsExactly(videoWork);

            // Keyword matches tag name case-insensitively
            var tagMatch = search.findFavorites(OWNER_ID, VISITOR_ID, null, null, "orchest",
                    new PageWindow(0, 20), ContentRating.GENERAL);
            assertThat(tagMatch.totalElements()).isEqualTo(1);
            assertThat(tagMatch.content()).extracting(row -> row.id()).containsExactly(musicWork);

            // LIKE wildcards (% and _) are escaped literally
            var wildcardLiteralMatch = search.findFavorites(OWNER_ID, VISITOR_ID, null, null, "100%_",
                    new PageWindow(0, 20), ContentRating.GENERAL);
            assertThat(wildcardLiteralMatch.totalElements()).isEqualTo(1);
            assertThat(wildcardLiteralMatch.content()).extracting(row -> row.id()).containsExactly(musicWork);

            var wildcardNonMatch = search.findFavorites(OWNER_ID, VISITOR_ID, null, null, "Work%One",
                    new PageWindow(0, 20), ContentRating.GENERAL);
            assertThat(wildcardNonMatch.totalElements()).isZero();

            // Combined collectionId + type + keyword
            var combinedMatch = search.findFavorites(OWNER_ID, VISITOR_ID, publicFolderA, ArticleType.VIDEO, "starlight",
                    new PageWindow(0, 20), ContentRating.GENERAL);
            assertThat(combinedMatch.totalElements()).isEqualTo(1);
            assertThat(combinedMatch.content()).extracting(row -> row.id()).containsExactly(videoWork);

            var combinedMismatchFolder = search.findFavorites(OWNER_ID, VISITOR_ID, publicFolderB, ArticleType.VIDEO, "starlight",
                    new PageWindow(0, 20), ContentRating.GENERAL);
            assertThat(combinedMismatchFolder.totalElements()).isZero();

            var combinedMismatchType = search.findFavorites(OWNER_ID, VISITOR_ID, null, ArticleType.LITERATURE, "orchestral",
                    new PageWindow(0, 20), ContentRating.GENERAL);
            assertThat(combinedMismatchType.totalElements()).isZero();

            // Visibility still enforced when keyword matches private-only article
            var visitorPrivateKeyword = search.findFavorites(OWNER_ID, VISITOR_ID, null, null, "Three",
                    new PageWindow(0, 20), ContentRating.GENERAL);
            assertThat(visitorPrivateKeyword.totalElements()).isZero();

            var ownerPrivateKeyword = search.findFavorites(OWNER_ID, OWNER_ID, null, null, "Three",
                    new PageWindow(0, 20), ContentRating.GENERAL);
            assertThat(ownerPrivateKeyword.totalElements()).isEqualTo(1);
            assertThat(ownerPrivateKeyword.content()).extracting(row -> row.id()).containsExactly(ARTICLE_THREE);
        } finally {
            jdbc.update("DELETE FROM content.article WHERE id IN (?, ?)", videoWork, musicWork);
            jdbc.update("DELETE FROM content.tag WHERE id IN (?, ?)", tagId, percentTagId);
        }
    }

    @Test
    void metricsCountsDistinctCollectedArticlesAcrossFolders() {
        // 5 total rows in collection_article across 3 folders, but only 3 distinct article_ids
        assertThat(metrics.getUserMetrics(OWNER_ID).favoriteCount()).isEqualTo(3L);
    }

    @Test
    void metricsRunsOneStatementAndSkipsCollectionQueryWhenFavoritesDisabled() {
        java.util.List<String> executedSql = new java.util.ArrayList<>();
        javax.sql.DataSource raw = PostgresIntegrationDatabase.dataSource();
        javax.sql.DataSource recording = (javax.sql.DataSource) java.lang.reflect.Proxy.newProxyInstance(
                javax.sql.DataSource.class.getClassLoader(),
                new Class<?>[]{javax.sql.DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(raw, args);
                    if ("getConnection".equals(method.getName()) && result instanceof java.sql.Connection conn) {
                        return java.lang.reflect.Proxy.newProxyInstance(
                                java.sql.Connection.class.getClassLoader(),
                                new Class<?>[]{java.sql.Connection.class},
                                (cProxy, cMethod, cArgs) -> {
                                    if ("prepareStatement".equals(cMethod.getName()) && cArgs != null && cArgs.length > 0 && cArgs[0] instanceof String sql) {
                                        executedSql.add(sql);
                                    }
                                    return cMethod.invoke(conn, cArgs);
                                });
                    }
                    return result;
                });
        var countingMetrics = new JdbcContentMetricsReader(new NamedParameterJdbcTemplate(recording));

        var selfMetrics = countingMetrics.getUserMetrics(OWNER_ID, true);
        assertThat(selfMetrics.literatureCount()).isEqualTo(3L);
        assertThat(selfMetrics.favoriteCount()).isEqualTo(3L);
        assertThat(executedSql).hasSize(1);
        assertThat(executedSql.getFirst()).contains("collection.user_collection");

        executedSql.clear();
        var publicMetrics = countingMetrics.getUserMetrics(OWNER_ID, false);
        assertThat(publicMetrics.literatureCount()).isEqualTo(3L);
        assertThat(publicMetrics.favoriteCount()).isZero();
        assertThat(executedSql).hasSize(1);
        assertThat(executedSql.getFirst()).doesNotContain("collection.user_collection");
        assertThat(executedSql.getFirst()).doesNotContain("collection.collection_article");
    }

    @Test
    void findFavoritesUsesSingleStatementForNormalAndEmptyPageZeroAndFallbackForOutOfRangeOffset() {
        java.util.List<String> executedSql = new java.util.ArrayList<>();
        javax.sql.DataSource recording = recordingDataSource(executedSql);
        var countingSearch = new JdbcContentSearchReader(
                new NamedParameterJdbcTemplate(recording), ContentPolicyTestFixture.allowingReads());

        // Normal page-0 query (deduplicated across folders) runs in 1 statement
        var ownerPage0 = countingSearch.findFavorites(OWNER_ID, OWNER_ID, null, null, null,
                new PageWindow(0, 2), ContentRating.GENERAL);
        assertThat(ownerPage0.totalElements()).isEqualTo(3L);
        assertThat(ownerPage0.content()).extracting(row -> row.id()).containsExactly(ARTICLE_ONE, ARTICLE_THREE);
        assertThat(executedSql).hasSize(1);
        assertThat(executedSql.getFirst()).contains("WITH matched AS MATERIALIZED");
        assertThat(executedSql.getFirst()).contains("selected AS MATERIALIZED");

        // Second page still runs in 1 statement when non-empty
        executedSql.clear();
        var ownerPage1 = countingSearch.findFavorites(OWNER_ID, OWNER_ID, null, null, null,
                new PageWindow(1, 2), ContentRating.GENERAL);
        assertThat(ownerPage1.totalElements()).isEqualTo(3L);
        assertThat(ownerPage1.content()).extracting(row -> row.id()).containsExactly(ARTICLE_TWO);
        assertThat(executedSql).hasSize(1);

        // Empty page-0 query (private folder for visitor) runs in 1 statement without fallback count
        executedSql.clear();
        var emptyPage0 = countingSearch.findFavorites(OWNER_ID, VISITOR_ID, privateFolder, null, "nonexistent",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(emptyPage0.totalElements()).isZero();
        assertThat(emptyPage0.content()).isEmpty();
        assertThat(executedSql).hasSize(1);

        // Out-of-range offset (offset > 0) returns empty content with exact totalElements via fallback count
        executedSql.clear();
        var outOfRange = countingSearch.findFavorites(OWNER_ID, OWNER_ID, null, null, null,
                new PageWindow(5, 2), ContentRating.GENERAL);
        assertThat(outOfRange.totalElements()).isEqualTo(3L);
        assertThat(outOfRange.content()).isEmpty();
        assertThat(executedSql).hasSize(2);
        assertThat(executedSql.get(1)).contains("SELECT COUNT(DISTINCT a.id)");
    }

    @Test
    void contentTagTrgmIndexExists() {
        String indexDef = jdbc.queryForObject("""
                SELECT indexdef
                FROM pg_indexes
                WHERE schemaname = 'content'
                  AND tablename = 'tag'
                  AND indexname = 'idx_content_tag_name_trgm'
                """, String.class);
        assertThat(indexDef).isNotNull();
        assertThat(indexDef).containsIgnoringCase("USING gin");
        assertThat(indexDef).contains("gin_trgm_ops");
    }

    private static javax.sql.DataSource recordingDataSource(java.util.List<String> executedSql) {
        javax.sql.DataSource raw = PostgresIntegrationDatabase.dataSource();
        return (javax.sql.DataSource) java.lang.reflect.Proxy.newProxyInstance(
                javax.sql.DataSource.class.getClassLoader(),
                new Class<?>[]{javax.sql.DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(raw, args);
                    if ("getConnection".equals(method.getName()) && result instanceof java.sql.Connection conn) {
                        return java.lang.reflect.Proxy.newProxyInstance(
                                java.sql.Connection.class.getClassLoader(),
                                new Class<?>[]{java.sql.Connection.class},
                                (cProxy, cMethod, cArgs) -> {
                                    if ("prepareStatement".equals(cMethod.getName())
                                            && cArgs != null && cArgs.length > 0 && cArgs[0] instanceof String sql) {
                                        executedSql.add(sql);
                                    }
                                    return cMethod.invoke(conn, cArgs);
                                });
                    }
                    return result;
                });
    }

    private void user(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, username, password, role, status,
                    created_at, updated_at, version, token_version
                ) VALUES (?, ?, 'integration-test', 'USER', 1,
                          CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "content-coll-user-" + id);
    }

    private void article(long id, String title) {
        article(id, title, ArticleType.LITERATURE);
    }

    private void article(long id, String title, ArticleType type) {
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, content_rating, published_at
                ) VALUES (?, ?, ?, 'PUBLISHED', 'PUBLIC', ?, '', 'GENERAL', CURRENT_TIMESTAMP)
                """, id, OWNER_ID, type.name(), title);
        if (type == ArticleType.LITERATURE) {
            jdbc.update("INSERT INTO content.literature_article (article_id) VALUES (?)", id);
        } else if (type == ArticleType.MUSIC) {
            jdbc.update("INSERT INTO content.music_article (article_id) VALUES (?)", id);
        }
        jdbc.update("INSERT INTO content.article_stat (article_id) VALUES (?)", id);
    }

    private long folder(long ownerId, String name, String visibility, boolean isDefault) {
        return jdbc.queryForObject("""
                INSERT INTO collection.user_collection (owner_id, name, visibility, is_default)
                VALUES (?, ?, ?, ?) RETURNING id
                """, Long.class, ownerId, name, visibility, isDefault);
    }

    private void collect(long collectionId, long articleId, String at) {
        jdbc.update("""
                INSERT INTO collection.collection_article (collection_id, article_id, added_by, created_at)
                VALUES (?, ?, ?, ?)
                """, collectionId, articleId, OWNER_ID, Timestamp.from(Instant.parse(at)));
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id IN (?, ?, ?)", ARTICLE_ONE, ARTICLE_TWO, ARTICLE_THREE);
        jdbc.update("DELETE FROM collection.user_collection WHERE owner_id IN (?, ?)", OWNER_ID, VISITOR_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", OWNER_ID, VISITOR_ID);
    }
}
