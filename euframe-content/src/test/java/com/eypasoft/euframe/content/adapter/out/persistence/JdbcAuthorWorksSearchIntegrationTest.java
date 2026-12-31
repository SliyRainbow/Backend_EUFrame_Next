package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.ContentPolicyTestFixture;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.AuthorWorkSort;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcAuthorWorksSearchIntegrationTest {
    private static final long AUTHOR_ID = 9_620_001L;
    private static final long WORK_OLD_MOST_LIKED = 9_620_101L;
    private static final long WORK_MID_MOST_VIEWED = 9_620_102L;
    private static final long WORK_NEW_TIE_LOW_ID = 9_620_103L;
    private static final long WORK_NEW_TIE_HIGH_ID = 9_620_104L;
    private static final long WORK_ADULT_ONLY = 9_620_105L;
    private static final long WORK_PRIVATE = 9_620_106L;
    private static final long TAG_ORCHESTRAL = 9_620_201L;
    private static final long TAG_WILDCARD = 9_620_202L;

    private JdbcTemplate jdbc;
    private JdbcContentSearchReader search;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        search = new JdbcContentSearchReader(new NamedParameterJdbcTemplate(dataSource),
                ContentPolicyTestFixture.allowingReads());
        cleanup();

        user(AUTHOR_ID);
        article(WORK_OLD_MOST_LIKED, "Starlight Melody PV", ArticleType.VIDEO, "PUBLIC", "GENERAL",
                "2026-09-01T00:00:00Z", 120L, 95L);
        article(WORK_MID_MOST_VIEWED, "Nightfall Piano Suite", ArticleType.MUSIC, "PUBLIC", "GENERAL",
                "2026-09-02T00:00:00Z", 500L, 40L);
        article(WORK_NEW_TIE_LOW_ID, "Autumn Sketchbook", ArticleType.LITERATURE, "PUBLIC", "GENERAL",
                "2026-09-03T00:00:00Z", 10L, 10L);
        // Same published_at as WORK_NEW_TIE_LOW_ID and no article_stat row (COALESCE -> 0)
        article(WORK_NEW_TIE_HIGH_ID, "Winter Chronicle", ArticleType.LITERATURE, "PUBLIC", "GENERAL",
                "2026-09-03T00:00:00Z", null, null);
        article(WORK_ADULT_ONLY, "Starlight After Dark", ArticleType.VIDEO, "PUBLIC", "ADULT",
                "2026-09-04T00:00:00Z", 999L, 999L);
        article(WORK_PRIVATE, "Starlight Private Draft", ArticleType.VIDEO, "PRIVATE", "GENERAL",
                "2026-09-05T00:00:00Z", 888L, 888L);

        jdbc.update("INSERT INTO content.tag (id, name, normalized_name) VALUES (?, ?, ?)",
                TAG_ORCHESTRAL, "Orchestral", "orchestral");
        jdbc.update("INSERT INTO content.tag (id, name, normalized_name) VALUES (?, ?, ?)",
                TAG_WILDCARD, "100%_Live", "100%_live");
        jdbc.update("INSERT INTO content.article_tag (article_id, tag_id, position) VALUES (?, ?, 0)",
                WORK_MID_MOST_VIEWED, TAG_ORCHESTRAL);
        jdbc.update("INSERT INTO content.article_tag (article_id, tag_id, position) VALUES (?, ?, 1)",
                WORK_MID_MOST_VIEWED, TAG_WILDCARD);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void ordersPublicWorksByLatestViewsAndLikesWhileEnforcingVisibilityAndRating() {
        var latest = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LATEST, null,
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(latest.totalElements()).isEqualTo(4);
        assertThat(latest.content()).extracting(row -> row.id()).containsExactly(
                WORK_NEW_TIE_HIGH_ID, WORK_NEW_TIE_LOW_ID, WORK_MID_MOST_VIEWED, WORK_OLD_MOST_LIKED);

        var byViews = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.VIEWS, null,
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(byViews.totalElements()).isEqualTo(4);
        assertThat(byViews.content()).extracting(row -> row.id()).containsExactly(
                WORK_MID_MOST_VIEWED, WORK_OLD_MOST_LIKED, WORK_NEW_TIE_LOW_ID, WORK_NEW_TIE_HIGH_ID);

        var byLikes = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LIKES, null,
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(byLikes.totalElements()).isEqualTo(4);
        assertThat(byLikes.content()).extracting(row -> row.id()).containsExactly(
                WORK_OLD_MOST_LIKED, WORK_MID_MOST_VIEWED, WORK_NEW_TIE_LOW_ID, WORK_NEW_TIE_HIGH_ID);

        // Adult viewer sees the ADULT work first under VIEWS, but PRIVATE remains hidden
        var adultByViews = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.VIEWS, null,
                new PageWindow(0, 20), ContentRating.ADULT);
        assertThat(adultByViews.totalElements()).isEqualTo(5);
        assertThat(adultByViews.content().getFirst().id()).isEqualTo(WORK_ADULT_ONLY);
    }

    @Test
    void filtersByCaseInsensitiveTitleAndTagKeywordAndEscapesLikeWildcards() {
        var titleMatch = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LATEST, "melody",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(titleMatch.totalElements()).isEqualTo(1);
        assertThat(titleMatch.content()).extracting(row -> row.id()).containsExactly(WORK_OLD_MOST_LIKED);

        var tagMatch = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.VIEWS, "ORCHEST",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(tagMatch.totalElements()).isEqualTo(1);
        assertThat(tagMatch.content()).extracting(row -> row.id()).containsExactly(WORK_MID_MOST_VIEWED);

        var wildcardLiteral = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LATEST, "100%_",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(wildcardLiteral.totalElements()).isEqualTo(1);
        assertThat(wildcardLiteral.content()).extracting(row -> row.id()).containsExactly(WORK_MID_MOST_VIEWED);

        var wildcardNotPattern = search.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LATEST, "Starlight%PV",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(wildcardNotPattern.totalElements()).isZero();
        assertThat(wildcardNotPattern.content()).isEmpty();

        var noMatch = search.findByAuthor(AUTHOR_ID, ArticleType.MUSIC, AuthorWorkSort.LIKES, "Starlight",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(noMatch.totalElements()).isZero();
        assertThat(noMatch.content()).isEmpty();
    }

    @Test
    void findByAuthorUsesSingleStatementForNormalAndEmptyPageZeroAndFallbackForOutOfRangeOffset() {
        List<String> executedSql = new ArrayList<>();
        var countingSearch = new JdbcContentSearchReader(
                new NamedParameterJdbcTemplate(recordingDataSource(executedSql)),
                ContentPolicyTestFixture.allowingReads());

        // Normal page-0 queries across LATEST, VIEWS, LIKES run in 1 statement
        var latestPage0 = countingSearch.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LATEST, null,
                new PageWindow(0, 2), ContentRating.GENERAL);
        assertThat(latestPage0.totalElements()).isEqualTo(4L);
        assertThat(latestPage0.content()).extracting(row -> row.id())
                .containsExactly(WORK_NEW_TIE_HIGH_ID, WORK_NEW_TIE_LOW_ID);
        assertThat(latestPage0.content().getFirst().viewCount()).isZero();
        assertThat(latestPage0.content().getFirst().likeCount()).isZero();
        assertThat(executedSql).hasSize(1);
        assertThat(executedSql.getFirst()).contains("WITH matched AS MATERIALIZED");
        assertThat(executedSql.getFirst()).contains("selected AS MATERIALIZED");

        // Second page under VIEWS preserves missing article_stat row (COALESCE -> 0) at end in 1 statement
        executedSql.clear();
        var viewsPage1 = countingSearch.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.VIEWS, null,
                new PageWindow(1, 2), ContentRating.GENERAL);
        assertThat(viewsPage1.totalElements()).isEqualTo(4L);
        assertThat(viewsPage1.content()).extracting(row -> row.id())
                .containsExactly(WORK_NEW_TIE_LOW_ID, WORK_NEW_TIE_HIGH_ID);
        assertThat(executedSql).hasSize(1);

        // Second page under LIKES preserves missing article_stat row (COALESCE -> 0) at end in 1 statement
        executedSql.clear();
        var likesPage1 = countingSearch.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LIKES, null,
                new PageWindow(1, 2), ContentRating.GENERAL);
        assertThat(likesPage1.totalElements()).isEqualTo(4L);
        assertThat(likesPage1.content()).extracting(row -> row.id())
                .containsExactly(WORK_NEW_TIE_LOW_ID, WORK_NEW_TIE_HIGH_ID);
        assertThat(executedSql).hasSize(1);

        // Tag keyword match with escaped wildcard runs in 1 statement
        executedSql.clear();
        var tagMatch = countingSearch.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.VIEWS, "100%_",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(tagMatch.totalElements()).isEqualTo(1L);
        assertThat(tagMatch.content()).extracting(row -> row.id()).containsExactly(WORK_MID_MOST_VIEWED);
        assertThat(executedSql).hasSize(1);

        // Empty page-0 query runs in 1 statement without fallback count
        executedSql.clear();
        var emptyPage0 = countingSearch.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.LATEST, "no-such-keyword",
                new PageWindow(0, 20), ContentRating.GENERAL);
        assertThat(emptyPage0.totalElements()).isZero();
        assertThat(emptyPage0.content()).isEmpty();
        assertThat(executedSql).hasSize(1);

        // Out-of-range offset (offset > 0) returns empty content with exact totalElements via fallback count
        executedSql.clear();
        var outOfRange = countingSearch.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.VIEWS, null,
                new PageWindow(5, 2), ContentRating.GENERAL);
        assertThat(outOfRange.totalElements()).isEqualTo(4L);
        assertThat(outOfRange.content()).isEmpty();
        assertThat(executedSql).hasSize(2);
        assertThat(executedSql.get(1)).contains("SELECT COUNT(*) FROM content.article a");
    }

    @Test
    void contentTagTrgmIndexExistsAndFindByAuthorSlicesBeforeLateralJoins() throws Exception {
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

        List<String> capturedSql = new ArrayList<>();
        List<Object> capturedArgs = new ArrayList<>();
        DataSource raw = PostgresIntegrationDatabase.dataSource();
        DataSource capturing = (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(raw, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection conn) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cProxy, cMethod, cArgs) -> {
                                    Object cRes = cMethod.invoke(conn, cArgs);
                                    if ("prepareStatement".equals(cMethod.getName())
                                            && cArgs != null && cArgs.length > 0
                                            && cArgs[0] instanceof String sql
                                            && cRes instanceof java.sql.PreparedStatement ps) {
                                        capturedSql.add(sql);
                                        return Proxy.newProxyInstance(
                                                java.sql.PreparedStatement.class.getClassLoader(),
                                                new Class<?>[]{java.sql.PreparedStatement.class},
                                                (pProxy, pMethod, pArgs) -> {
                                                    if (pMethod.getName().startsWith("set")
                                                            && pArgs != null && pArgs.length >= 2
                                                            && pArgs[0] instanceof Integer idx) {
                                                        while (capturedArgs.size() < idx) {
                                                            capturedArgs.add(null);
                                                        }
                                                        capturedArgs.set(idx - 1, pArgs[1]);
                                                    }
                                                    return pMethod.invoke(ps, pArgs);
                                                });
                                    }
                                    return cRes;
                                });
                    }
                    return result;
                });

        var reader = new JdbcContentSearchReader(
                new NamedParameterJdbcTemplate(capturing), ContentPolicyTestFixture.allowingReads());
        reader.findByAuthor(AUTHOR_ID, null, AuthorWorkSort.VIEWS, "orchest",
                new PageWindow(0, 2), ContentRating.GENERAL);
        assertThat(capturedSql).hasSize(1);

        List<String> planLines = new ArrayList<>();
        try (Connection conn = raw.getConnection();
             var ps = conn.prepareStatement("EXPLAIN (FORMAT TEXT) " + capturedSql.getFirst())) {
            for (int i = 0; i < capturedArgs.size(); i++) {
                ps.setObject(i + 1, capturedArgs.get(i));
            }
            try (var rs = ps.executeQuery()) {
                while (rs.next()) {
                    planLines.add(rs.getString(1));
                }
            }
        }
        String plan = String.join("\n", planLines);
        int cteSelectedIdx = plan.indexOf("CTE selected");
        int limitIdx = plan.indexOf("Limit", cteSelectedIdx);
        int cteScanSelectedIdx = plan.indexOf("CTE Scan on selected");
        assertThat(cteSelectedIdx).as("EXPLAIN plan should materialize selected CTE:\n%s", plan).isGreaterThan(-1);
        assertThat(limitIdx).as("EXPLAIN plan should slice with Limit inside selected CTE:\n%s", plan)
                .isGreaterThan(cteSelectedIdx);
        assertThat(cteScanSelectedIdx)
                .as("EXPLAIN plan should hydrate LATERAL joins from sliced selected CTE:\n%s", plan)
                .isGreaterThan(limitIdx);
    }

    private static DataSource recordingDataSource(List<String> executedSql) {
        DataSource raw = PostgresIntegrationDatabase.dataSource();
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(raw, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection conn) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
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
                """, id, "content-author-search-" + id);
    }

    private void article(long id, String title, ArticleType type, String visibility, String rating,
                         String publishedAt, Long views, Long likes) {
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, body_html, content_rating, published_at
                ) VALUES (?, ?, ?, 'PUBLISHED', ?, ?, '', ?, ?)
                """, id, AUTHOR_ID, type.name(), visibility, title, rating, Timestamp.from(Instant.parse(publishedAt)));
        if (type == ArticleType.LITERATURE) {
            jdbc.update("INSERT INTO content.literature_article (article_id) VALUES (?)", id);
        } else if (type == ArticleType.MUSIC) {
            jdbc.update("INSERT INTO content.music_article (article_id) VALUES (?)", id);
        }
        if (views != null || likes != null) {
            jdbc.update("INSERT INTO content.article_stat (article_id, view_count, like_count) VALUES (?, ?, ?)",
                    id, views == null ? 0L : views, likes == null ? 0L : likes);
        }
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE id IN (?, ?, ?, ?, ?, ?)",
                WORK_OLD_MOST_LIKED, WORK_MID_MOST_VIEWED, WORK_NEW_TIE_LOW_ID,
                WORK_NEW_TIE_HIGH_ID, WORK_ADULT_ONLY, WORK_PRIVATE);
        jdbc.update("DELETE FROM content.tag WHERE id IN (?, ?)", TAG_ORCHESTRAL, TAG_WILDCARD);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", AUTHOR_ID);
    }
}
