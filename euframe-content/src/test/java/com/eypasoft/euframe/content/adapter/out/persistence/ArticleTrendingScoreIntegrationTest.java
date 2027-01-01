package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.ContentScope;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies materialized trending score behavior on real PostgreSQL:
 * execution plans (bounded index scan, no WindowAgg over content.article, no Seq Scan on article_view_daily),
 * cache revision & search outbox safety on refresh, batched upserts, and initial score creation on publish.
 */
class ArticleTrendingScoreIntegrationTest {

    private static final long AUTHOR = 9_745_001L;
    private static final long BASE_ARTICLE = 9_745_100L;
    private static final int FIXTURE_COUNT = 2_000;
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private NamedParameterJdbcTemplate named;
    private JdbcArticleTrendingScoreAdapter scoreAdapter;

    @BeforeEach
    void setUp() {
        dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        named = new NamedParameterJdbcTemplate(dataSource);
        scoreAdapter = new JdbcArticleTrendingScoreAdapter(named);
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, nickname, password, status, role,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, 'ScoreIT', 'integration-test', 1, 'USER', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, AUTHOR, "trending-score-it-" + AUTHOR);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void unseededTrendingCuratedBackfillAndRecommendationUseIndexedScoreWithoutWindowAggOrDailyViewScan() throws Exception {
        seedSyntheticCatalog(FIXTURE_COUNT);
        int refreshed = scoreAdapter.refreshAll(FeedTestClock.INSTANCE.today());
        assertThat(refreshed).isGreaterThanOrEqualTo(FIXTURE_COUNT);
        jdbc.execute("ANALYZE content.article");
        jdbc.execute("ANALYZE content.article_trending_score");
        jdbc.execute("ANALYZE identity.user_account");

        var capturing = new CapturingJdbc(dataSource);
        var feedReader = new JdbcContentFeedReader(capturing, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads());
        var recommendationReader = new JdbcContentRecommendationReader(capturing, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads());

        // 1. Unseeded trending feed
        var trendingRows = feedReader.read(new ContentFeedReader.FeedRequest(
                null, ContentFeedReader.FeedSort.TRENDING, null, 20, ContentRating.GENERAL,
                List.of(), List.of(), null, FeedTestClock.INSTANCE.today()));
        assertThat(trendingRows).hasSize(20);
        assertPlanUsesMaterializedIndex("unseeded trending feed", capturing.explainLastMainQuery());

        // 2. Curated backfill (no hero picks -> full backfill from trending score)
        var curatedRows = feedReader.read(new ContentFeedReader.FeedRequest(
                ArticleType.LITERATURE, ContentFeedReader.FeedSort.CURATED, null, 6, ContentRating.GENERAL,
                List.of(), List.of(), null, FeedTestClock.INSTANCE.today()));
        assertThat(curatedRows).hasSize(6);
        assertPlanUsesMaterializedIndex("curated backfill", capturing.explainLastMainQuery());

        // 3. Recommendation trending recall
        var recRows = recommendationReader.trending(ContentRating.GENERAL, 20, ContentScope.ALL);
        assertThat(recRows).hasSize(20);
        assertPlanUsesMaterializedIndex("recommendation trending", capturing.explainLastMainQuery());

        // 4. Seeded trending page 1 (bounded band 0 index scan, no WindowAgg)
        var seededPage1 = feedReader.read(new ContentFeedReader.FeedRequest(
                null, ContentFeedReader.FeedSort.TRENDING, null, 20, ContentRating.GENERAL,
                List.of(), List.of(), 42L, FeedTestClock.INSTANCE.today()));
        assertThat(seededPage1).hasSize(20);
        String seededPage1Plan = capturing.explainLastMainQuery();
        assertPlanUsesMaterializedIndex("seeded trending page 1", seededPage1Plan);

        // 5. Seeded trending page 2 (resuming from page 1 cursor, bounded index scan, no WindowAgg)
        var lastPage1 = seededPage1.getLast();
        var page2Cursor = ContentFeedReader.FeedCursor.trending(
                lastPage1.rankKey(), lastPage1.id(), lastPage1.bandStartScore(), lastPage1.bandStartId());
        var seededPage2 = feedReader.read(new ContentFeedReader.FeedRequest(
                null, ContentFeedReader.FeedSort.TRENDING, page2Cursor, 20, ContentRating.GENERAL,
                List.of(), List.of(), 42L, FeedTestClock.INSTANCE.today()));
        assertThat(seededPage2).hasSize(20);
        assertThat(seededPage2).extracting(ContentFeedReader.FeedRow::id)
                .doesNotContainAnyElementsOf(seededPage1.stream().map(ContentFeedReader.FeedRow::id).toList());
        String seededPage2Plan = capturing.explainLastMainQuery();
        assertPlanUsesMaterializedIndex("seeded trending page 2", seededPage2Plan);

        // 6. Seeded trending band-2 scan (crossing beyond first 200-row band)
        var fullBand1 = feedReader.read(new ContentFeedReader.FeedRequest(
                null, ContentFeedReader.FeedSort.TRENDING, null, JdbcContentFeedReader.SHUFFLE_BAND_SIZE + 5,
                ContentRating.GENERAL, List.of(), List.of(), 42L, FeedTestClock.INSTANCE.today()));
        assertThat(fullBand1).hasSize(JdbcContentFeedReader.SHUFFLE_BAND_SIZE + 5);
        assertThat(fullBand1.getLast().bandStartScore()).isNotNull();
        assertThat(fullBand1.getLast().bandStartId()).isNotNull();
        assertPlanUsesMaterializedIndex("seeded trending band 2", capturing.explainLastMainQuery());
    }

    @Test
    void refreshJobDoesNotAdvanceCacheRevisionsOrEnqueueSearchOutbox() {
        seedSyntheticCatalog(25);
        long articleRevBefore = cacheRevision("content-article");
        long feedRevBefore = cacheRevision("content-feed");
        Long dirtySeqBefore = jdbc.queryForObject(
                "SELECT COALESCE(MAX(revision_seq), 0) FROM system.search_index_dirty WHERE scope = 'ARTICLE'", Long.class);

        // Use a small batch size to exercise multi-batch keyset looping.
        var smallBatchAdapter = new JdbcArticleTrendingScoreAdapter(named, 7);
        int processed = smallBatchAdapter.refreshAll(FeedTestClock.INSTANCE.today());
        assertThat(processed).isGreaterThanOrEqualTo(25);

        assertThat(cacheRevision("content-article")).isEqualTo(articleRevBefore);
        assertThat(cacheRevision("content-feed")).isEqualTo(feedRevBefore);
        Long dirtySeqAfter = jdbc.queryForObject(
                "SELECT COALESCE(MAX(revision_seq), 0) FROM system.search_index_dirty WHERE scope = 'ARTICLE'", Long.class);
        assertThat(dirtySeqAfter).isEqualTo(dirtySeqBefore);
    }

    @Test
    void creatingAnArticleInsertsInitialTrendingScoreRowBeforeScheduledRefresh() {
        var creator = new JdbcCreateContentArticleAdapter(named, FeedTestClock.INSTANCE);
        Instant publishedAt = Instant.parse("2026-06-20T00:00:00Z");
        ContentArticleWriteModel model = new ContentArticleWriteModel(
                ArticleType.LITERATURE,
                ArticleStatus.PUBLISHED,
                ArticleVisibility.PUBLIC,
                "Freshly Created Trending Article",
                "Summary",
                "<p>Body</p>",
                List.of(),
                null,
                ContentRating.GENERAL,
                publishedAt,
                List.of(),
                List.of(),
                new ContentArticleWriteModel.LiteratureWriteModel(List.of(
                        new ContentArticleWriteModel.LiteratureChapterWriteModel(
                                null, "Chapter 1", 0,
                                new ContentArticleWriteModel.ChapterText("<p>Body</p>", "Body", 120, List.of()))
                ))
        );

        var created = creator.create(UUID.randomUUID(), AUTHOR, "a".repeat(64), model);
        Map<String, Object> scoreRow = jdbc.queryForMap("""
                SELECT recent_trending_score, historical_trending_score, has_recent_views, ranking_day
                FROM content.article_trending_score
                WHERE article_id = ?
                """, created.articleId());
        assertThat(((Number) scoreRow.get("recent_trending_score")).doubleValue()).isEqualTo(0.0);
        assertThat(((Number) scoreRow.get("historical_trending_score")).doubleValue()).isGreaterThan(0.0);
        assertThat(scoreRow.get("has_recent_views")).isEqualTo(false);
        assertThat(scoreRow.get("ranking_day")).isEqualTo(java.sql.Date.valueOf(FeedTestClock.INSTANCE.today()));

        var feedReader = new JdbcContentFeedReader(named, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads());
        var rows = feedReader.read(new ContentFeedReader.FeedRequest(
                ArticleType.LITERATURE, ContentFeedReader.FeedSort.TRENDING, null, 20, ContentRating.GENERAL,
                List.of(), List.of(), null, FeedTestClock.INSTANCE.today()));
        assertThat(rows).extracting(ContentFeedReader.FeedRow::id).contains(created.articleId());
    }

    private void seedSyntheticCatalog(int count) {
        jdbc.update("""
                INSERT INTO content.article (
                    id, author_id, article_type, status, visibility, title, summary, body_html,
                    content_rating, published_at
                )
                SELECT ? + n, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'score-it ' || n, '', '',
                       'GENERAL', CAST(? AS timestamptz) + (n % 30) * INTERVAL '1 hour'
                FROM generate_series(1, ?) n
                """, BASE_ARTICLE, AUTHOR, Timestamp.from(Instant.parse("2026-06-01T00:00:00Z")), count);
        jdbc.update("""
                INSERT INTO content.article_stat (article_id, view_count, like_count, comment_count, favorite_count)
                SELECT ? + n, n % 5000, n % 100, n % 30, n % 20
                FROM generate_series(1, ?) n
                """, BASE_ARTICLE, count);
        jdbc.update("""
                INSERT INTO content.article_view_daily (article_id, viewed_on, view_count)
                SELECT ? + n, CAST(? AS date) - (n % 7), 1 + (n % 40)
                FROM generate_series(1, ?) n
                WHERE n % 5 = 0
                """, BASE_ARTICLE, java.sql.Date.valueOf(FeedTestClock.INSTANCE.today()), count);
    }

    private long cacheRevision(String cacheName) {
        Long rev = jdbc.queryForObject(
                "SELECT revision FROM system.cache_revision WHERE cache_name = ?", Long.class, cacheName);
        assertThat(rev).isNotNull();
        return rev;
    }

    private void assertPlanUsesMaterializedIndex(String label, String explainJson) throws Exception {
        JsonNode root = MAPPER.readTree(explainJson);
        List<JsonNode> nodes = new ArrayList<>();
        collectPlanNodes(root.get(0).get("Plan"), nodes);

        boolean scansTrendingScoreIndex = nodes.stream().anyMatch(node ->
                "article_trending_score".equals(node.path("Relation Name").asText())
                        && node.path("Node Type").asText().contains("Index"));
        assertThat(scansTrendingScoreIndex)
                .as("%s should use an index scan on content.article_trending_score. Plan: %s", label, explainJson)
                .isTrue();

        boolean hasDailyViewSeqScan = nodes.stream().anyMatch(node ->
                "article_view_daily".equals(node.path("Relation Name").asText())
                        && "Seq Scan".equals(node.path("Node Type").asText()));
        assertThat(hasDailyViewSeqScan)
                .as("%s must not Seq Scan content.article_view_daily. Plan: %s", label, explainJson)
                .isFalse();

        boolean hasWindowAggOverArticle = nodes.stream().anyMatch(node ->
                "WindowAgg".equals(node.path("Node Type").asText())
                        && (subtreeMentionsRelation(node, "article_trending_score")
                                || (subtreeMentionsRelation(node, "article")
                                        && !subtreeMentionsRelation(node, "hero_pick"))));
        assertThat(hasWindowAggOverArticle)
                .as("%s must not run WindowAgg over content.article. Plan: %s", label, explainJson)
                .isFalse();
    }

    private static void collectPlanNodes(JsonNode node, List<JsonNode> out) {
        if (node == null || !node.isObject()) return;
        out.add(node);
        JsonNode plans = node.get("Plans");
        if (plans != null && plans.isArray()) {
            for (JsonNode child : plans) {
                collectPlanNodes(child, out);
            }
        }
    }

    private static boolean subtreeMentionsRelation(JsonNode node, String relationName) {
        if (node == null || !node.isObject()) return false;
        if (relationName.equals(node.path("Relation Name").asText())) return true;
        JsonNode plans = node.get("Plans");
        if (plans != null && plans.isArray()) {
            for (JsonNode child : plans) {
                if (subtreeMentionsRelation(child, relationName)) return true;
            }
        }
        return false;
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article_command WHERE actor_id = ?", AUTHOR);
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", AUTHOR);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", AUTHOR);
    }

    private static final class CapturingJdbc extends NamedParameterJdbcTemplate {
        private String lastMainSql;
        private SqlParameterSource lastMainParams;

        CapturingJdbc(DataSource dataSource) {
            super(dataSource);
        }

        @Override
        public <T> List<T> query(String sql, SqlParameterSource paramSource, RowMapper<T> rowMapper) {
            if (sql.contains("content.article_trending_score")) {
                lastMainSql = sql;
                lastMainParams = paramSource;
            }
            return super.query(sql, paramSource, rowMapper);
        }

        String explainLastMainQuery() {
            assertThat(lastMainSql).as("Expected a query referencing content.article_trending_score").isNotNull();
            return queryForObject("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + lastMainSql,
                    lastMainParams, String.class);
        }
    }
}
