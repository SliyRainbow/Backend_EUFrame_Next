package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.query.ContentFeedQueryService;
import com.eypasoft.euframe.content.api.query.ContentFeedView;
import com.eypasoft.euframe.content.api.query.ContentScope;
import com.eypasoft.euframe.content.api.query.TitleMatch;
import com.eypasoft.euframe.content.application.query.ContentRecommendationQueryService;
import com.eypasoft.euframe.content.api.query.ScoredContent;
import com.eypasoft.euframe.content.api.query.TagStatistics;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * 推荐从内容模块取的原料，在真 PostgreSQL 上验证：每一路召回与补特征都守住可见性和分级，
 * 标签召回的余弦归一化与排除集合，按 id 渲染保持调用方给的顺序。
 */
class ContentRecommendationSourceIntegrationTest {
    private static final long AUTHOR_A = 9_750_001L;
    private static final long AUTHOR_B = 9_750_002L;
    private static final Instant T0 = Instant.parse("2026-06-20T00:00:00Z");

    private static final long PONY = 9_750_101L;
    private static final long FUNNY = 9_750_102L;
    private static final long REPOST = 9_750_103L;
    private static final long RARE = 9_750_104L;

    /** A 发的，「暮光」「搞笑」，10 天前 */
    private static final long W1 = 9_750_201L;
    /** A 发的，「暮光」，20 天前 */
    private static final long W2 = 9_750_202L;
    /** B 发的，四个标签都有，5 天前，播放 1000 */
    private static final long W3 = 9_750_203L;
    /** B 发的 TEEN，「暮光」「搞笑」，1 天前 */
    private static final long TEEN = 9_750_204L;
    /** 不公开、已删除：谁都不该拿到 */
    private static final long UNLISTED = 9_750_205L;
    private static final long DELETED = 9_750_206L;
    /** B 发的，没有标签，2 天前 */
    private static final long UNTAGGED = 9_750_207L;

    private JdbcTemplate jdbc;
    private ContentRecommendationQueryService recommendation;
    private ContentFeedQueryService feed;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(dataSource);
        recommendation = new ContentRecommendationQueryService(new JdbcContentRecommendationReader(named, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads()));
        feed = new ContentFeedQueryService(
                new JdbcContentFeedReader(named, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads()),
                new JdbcMediaAssetReader(named, JsonMapper.builder().build()),
                com.eypasoft.euframe.content.application.port.out.PreviewMediaDelivery.of(asset -> new MediaDeliveryPort.AccessGrant(
                        "https://cdn.example/" + asset.storageKey(), T0)),
                new JdbcTaxonomyCatalogAdapter(named),
                Optional.empty(), FeedTestClock.INSTANCE);
        cleanup();
        author(AUTHOR_A);
        author(AUTHOR_B);
        tag(PONY, "暮光");
        tag(FUNNY, "搞笑");
        tag(REPOST, "搬运");
        tag(RARE, "冷门");
        article(W1, AUTHOR_A, "GENERAL", "PUBLIC", 10, 0, PONY, FUNNY);
        article(W2, AUTHOR_A, "GENERAL", "PUBLIC", 20, 0, PONY);
        article(W3, AUTHOR_B, "GENERAL", "PUBLIC", 5, 1000, PONY, FUNNY, REPOST, RARE);
        article(TEEN, AUTHOR_B, "TEEN", "PUBLIC", 1, 0, PONY, FUNNY);
        article(UNLISTED, AUTHOR_A, "GENERAL", "UNLISTED", 1, 0, PONY);
        article(DELETED, AUTHOR_A, "GENERAL", "PUBLIC", 1, 0, PONY);
        jdbc.update("UPDATE content.article SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", DELETED);
        article(UNTAGGED, AUTHOR_B, "GENERAL", "PUBLIC", 2, 0);
        new JdbcArticleTrendingScoreAdapter(named).refreshAll(FeedTestClock.INSTANCE.today());
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void scopeFiltersEveryCandidateChannelBeforeItsLimitAndStillEnforcesVisibility() {
        long parentTerm = 9_750_801L;
        long term = 9_750_802L;
        jdbc.update("""
                INSERT INTO content.taxonomy_term (id, article_type, term_key, name_zh, name_en)
                VALUES (?, 'LITERATURE', 'recommendation-parent', 'Parent', 'Parent')
                """, parentTerm);
        jdbc.update("""
                INSERT INTO content.taxonomy_term (id, article_type, term_key, name_zh, name_en, parent_id)
                VALUES (?, 'LITERATURE', 'recommendation-test', 'Test', 'Test', ?)
                """, term, parentTerm);
        for (long id : List.of(W2, TEEN, UNLISTED, DELETED)) {
            jdbc.update("""
                    INSERT INTO content.article_taxonomy (article_id, article_type, term_id)
                    VALUES (?, 'LITERATURE', ?)
                    """, id, term);
        }
        jdbc.update("UPDATE content.article SET article_type = 'VIDEO' WHERE id = ?", W1);
        ContentScope scope = new ContentScope(ArticleType.LITERATURE, "recommendation-test");
        Instant since = T0.minusSeconds(40 * 86_400L);

        assertThat(recommendation.trending(ContentRating.GENERAL, 1, scope))
                .extracting(ScoredContent::articleId).containsExactly(W2);
        assertThat(recommendation.trending(ContentRating.GENERAL, 1, new ContentScope(ArticleType.LITERATURE, "recommendation-parent")))
                .extracting(ScoredContent::articleId).containsExactly(W2);
        assertThat(recommendation.discover(ContentRating.GENERAL, List.of(), 42, 1, scope))
                .extracting(ScoredContent::articleId).containsExactly(W2);
        assertThat(recommendation.discover(ContentRating.GENERAL, List.of(W2), 42, 1, scope)).isEmpty();
        assertThat(recommendation.matchingTags(Map.of(PONY, 1.0), ContentRating.GENERAL, List.of(), 1, scope))
                .extracting(ScoredContent::articleId).containsExactly(W2);
        assertThat(recommendation.publishedSince(since, ContentRating.GENERAL, 1, scope))
                .extracting(ScoredContent::articleId).containsExactly(W2);
        assertThat(recommendation.publishedByAuthorsSince(List.of(AUTHOR_A, AUTHOR_B), since, ContentRating.GENERAL, 1, scope))
                .extracting(ScoredContent::articleId).containsExactly(W2);
        assertThat(recommendation.similarTitles(List.of(W3), ContentRating.GENERAL, List.of(), 1, scope))
                .extracting(TitleMatch::articleId).containsExactly(W2);
        assertThat(recommendation.features(List.of(W1, W2, W3, TEEN, UNLISTED, DELETED), ContentRating.GENERAL, scope))
                .containsOnlyKeys(W2);
        assertThat(recommendation.trending(ContentRating.GENERAL, 10, new ContentScope(ArticleType.VIDEO, null)))
                .extracting(ScoredContent::articleId).containsExactly(W1);
        assertThat(recommendation.trending(ContentRating.GENERAL, 10, new ContentScope(ArticleType.LITERATURE, "missing")))
                .isEmpty();
        jdbc.update("UPDATE content.taxonomy_term SET active = false WHERE id = ?", term);
        assertThat(recommendation.trending(ContentRating.GENERAL, 10, scope)).isEmpty();
        jdbc.update("UPDATE content.taxonomy_term SET active = true WHERE id = ?", term);
        jdbc.update("UPDATE content.taxonomy_term SET active = false WHERE id = ?", parentTerm);
        assertThat(recommendation.features(List.of(W2), ContentRating.GENERAL, scope)).isEmpty();
    }

    @Test
    void featuresCoverOnlyWorksTheViewerMaySee() {
        var general = recommendation.features(List.of(W1, W3, TEEN, UNLISTED, DELETED, UNTAGGED, 1L), ContentRating.GENERAL);

        assertThat(general).containsOnlyKeys(W1, W3, UNTAGGED);
        assertThat(general.get(W3).tagIds()).containsExactly(PONY, FUNNY, REPOST, RARE);
        assertThat(general.get(W3).authorId()).isEqualTo(AUTHOR_B);
        assertThat(general.get(W3).type()).isEqualTo(ArticleType.LITERATURE);
        assertThat(general.get(UNTAGGED).tagIds()).isEmpty();
        assertThat(recommendation.features(List.of(TEEN), ContentRating.TEEN)).containsOnlyKeys(TEEN);
    }

    @Test
    void catalogueDiscoveryIncludesUntaggedAndOldWorksAndIsRepeatable() {
        var first = recommendation.discover(ContentRating.GENERAL, List.of(), 42, 100, ContentScope.ALL);
        assertThat(first).extracting(ScoredContent::articleId).containsExactlyInAnyOrder(W1, W2, W3, UNTAGGED);
        assertThat(recommendation.discover(ContentRating.GENERAL, List.of(), 42, 100, ContentScope.ALL)).isEqualTo(first);
        assertThat(recommendation.discover(ContentRating.GENERAL, List.of(), 7, 100, ContentScope.ALL)).isNotEqualTo(first);
    }

    @Test
    void tagStatisticsCountPublicWorksOfEveryRating() {
        TagStatistics statistics = recommendation.tagStatistics();

        // 不公开、已删除的不算；TEEN 算——分布是基准，不是给谁看的列表
        assertThat(statistics.corpusSize()).isEqualTo(5);
        assertThat(statistics.frequencyOf(PONY)).isEqualTo(4);
        assertThat(statistics.frequencyOf(FUNNY)).isEqualTo(3);
        assertThat(statistics.frequencyOf(RARE)).isEqualTo(1);
    }

    @Test
    void tagMatchesAreNormalisedByHowManyTagsAWorkCarries() {
        List<ScoredContent> matches = recommendation.matchingTags(
                Map.of(PONY, 1.0, FUNNY, 2.0), ContentRating.GENERAL, List.of(), 10);

        // W1 = 3 / √2 ≈ 2.12；W3 同样命中 3 分但贴了 4 个标签 = 3 / √4 = 1.5；W2 = 1 / √1
        assertThat(matches).extracting(ScoredContent::articleId).containsExactly(W1, W3, W2);
        assertThat(matches.getFirst().score()).isCloseTo(3 / Math.sqrt(2), within(1e-9));
        assertThat(matches.get(1).score()).isCloseTo(1.5, within(1e-9));
    }

    @Test
    void tagMatchesSkipExcludedWorksAndRespectTheRating() {
        assertThat(recommendation.matchingTags(Map.of(PONY, 1.0, FUNNY, 2.0), ContentRating.GENERAL, List.of(W1), 10))
                .extracting(ScoredContent::articleId).containsExactly(W3, W2);
        // TEEN 与 W1 同分：按 id 倒序
        assertThat(recommendation.matchingTags(Map.of(PONY, 1.0, FUNNY, 2.0), ContentRating.TEEN, List.of(), 2))
                .extracting(ScoredContent::articleId).containsExactly(TEEN, W1);
    }

    @Test
    void trendingFreshAndFollowedChannelsOnlyReturnVisibleWorks() {
        assertThat(recommendation.trending(ContentRating.GENERAL, 10)).extracting(ScoredContent::articleId)
                .containsExactly(W3, UNTAGGED, W1, W2);
        assertThat(recommendation.publishedSince(T0.minusSeconds(15 * 86_400L), ContentRating.GENERAL, 10))
                .extracting(ScoredContent::articleId).containsExactly(UNTAGGED, W3, W1);
        assertThat(recommendation.publishedByAuthorsSince(List.of(AUTHOR_A), T0.minusSeconds(15 * 86_400L),
                ContentRating.GENERAL, 10)).extracting(ScoredContent::articleId).containsExactly(W1);
        assertThat(recommendation.publishedByAuthorsSince(List.of(AUTHOR_A, AUTHOR_B), T0.minusSeconds(15 * 86_400L),
                ContentRating.TEEN, 10)).extracting(ScoredContent::articleId).containsExactly(TEEN, UNTAGGED, W3, W1);
    }

    @Test
    void renderingByIdKeepsTheCallersOrderAndDropsWhatTheViewerCannotSee() {
        assertThat(ids(feed.listVisible(List.of(W3, UNLISTED, W1, TEEN, DELETED, 1L, W3), ContentRating.GENERAL)))
                .containsExactly(W3, W1);
        assertThat(ids(feed.listVisible(List.of(TEEN, W3), ContentRating.TEEN))).containsExactly(TEEN, W3);
        assertThat(feed.listVisible(List.of(), ContentRating.ADULT)).isEmpty();
    }

    private static List<Long> ids(List<ContentFeedView.Item> items) {
        return items.stream().map(item -> Long.parseLong(item.id())).toList();
    }

    private void author(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, nickname, password, status, role,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, 'Source', 'integration-test', 1, 'USER', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, id, "recommendation-source-" + id);
    }

    private void tag(long id, String name) {
        jdbc.update("INSERT INTO content.tag (id, name, normalized_name) VALUES (?, ?, ?)", id, name, name + id);
    }

    private void article(long id, long author, String rating, String visibility, int daysBeforeT0, long views,
                         long... tags) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, summary, body_html,
                                             content_rating, published_at)
                VALUES (?, ?, 'LITERATURE', 'PUBLISHED', ?, ?, '', '', ?, ?)
                """, id, author, visibility, "source " + id, rating,
                Timestamp.from(T0.minusSeconds(daysBeforeT0 * 86_400L)));
        jdbc.update("INSERT INTO content.article_stat (article_id, view_count) VALUES (?, ?)", id, views);
        for (int position = 0; position < tags.length; position++) {
            jdbc.update("INSERT INTO content.article_tag (article_id, tag_id, position) VALUES (?, ?, ?)",
                    id, tags[position], position);
        }
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE author_id IN (?, ?)", AUTHOR_A, AUTHOR_B);
        jdbc.update("DELETE FROM content.taxonomy_term WHERE id IN (9750802, 9750801)");
        jdbc.update("DELETE FROM content.tag WHERE id IN (?, ?, ?, ?)", PONY, FUNNY, REPOST, RARE);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR_A, AUTHOR_B);
    }
}
