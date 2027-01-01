package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.query.ContentFeedQueryService;
import com.eypasoft.euframe.content.api.query.ContentFeedView;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 首页「推荐」的热度排序（trending），在真 PostgreSQL 上验证：
 * 排序口径（近期的互动压过陈年的累计）、keyset 翻页不重不漏、分级门禁、「换一换」的可重复与可翻页。
 *
 * <p>热度键与时间无关，所以夹具用固定日期；期望顺序的算式写在各个常量旁边（半衰期 90 天）。</p>
 */
class ContentTrendingFeedIntegrationTest {
    private static final long AUTHOR = 9_740_001L;
    private static final Instant T0 = Instant.parse("2026-06-20T00:00:00Z");

    // 热度键 = ln(1 + 互动分) − ln2 × 早发天数 / 90（相对 T0；互动分只用播放量）
    /** 刚发 10 天、300 播放：ln 301 − 0.077 ≈ 5.63 */
    private static final long RECENT = 9_740_101L;
    /** 400 天前、5000 播放：ln 5001 − 3.08 ≈ 5.44 */
    private static final long OLD_HIT = 9_740_102L;
    /** 200 天前、1000 播放：ln 1001 − 1.54 ≈ 5.37 */
    private static final long LAST_YEAR = 9_740_103L;
    /** 刚发 5 天、还没人看：ln 1 − 0.04 ≈ −0.04 */
    private static final long BRAND_NEW = 9_740_104L;
    /** 分级在 GENERAL 之上的两篇，热度都压过上面所有作品 */
    private static final long TEEN_HIT = 9_740_105L;
    private static final long ADULT_HIT = 9_740_106L;
    /** 不公开的作品：任何人、任何排序都不该出现 */
    private static final long UNLISTED = 9_740_107L;
    private static final List<Long> ALL = List.of(RECENT, OLD_HIT, LAST_YEAR, BRAND_NEW, TEEN_HIT, ADULT_HIT, UNLISTED);

    private JdbcTemplate jdbc;
    private JdbcArticleTrendingScoreAdapter scoreAdapter;
    private ContentFeedQueryService service;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(dataSource);
        scoreAdapter = new JdbcArticleTrendingScoreAdapter(named);
        service = new ContentFeedQueryService(
                new JdbcContentFeedReader(named, FeedTestClock.INSTANCE,
                ContentPolicyTestFixture.allowingReads()),
                new JdbcMediaAssetReader(named, JsonMapper.builder().build()),
                com.eypasoft.euframe.content.application.port.out.PreviewMediaDelivery.of(asset ->
                        new com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.AccessGrant(
                        "https://cdn.example/" + asset.storageKey(), Instant.parse("2026-07-19T01:00:00Z"))),
                new JdbcTaxonomyCatalogAdapter(named),
                Optional.empty(), FeedTestClock.INSTANCE);
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, nickname, password, status, role,
                                                   created_at, updated_at, version, token_version)
                VALUES (?, ?, 'Trending', 'integration-test', 1, 'USER', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                """, AUTHOR, "trending-it-" + AUTHOR);
        article(RECENT, "GENERAL", "PUBLIC", 10, 300);
        article(OLD_HIT, "GENERAL", "PUBLIC", 400, 5000);
        article(LAST_YEAR, "GENERAL", "PUBLIC", 200, 1000);
        article(BRAND_NEW, "GENERAL", "PUBLIC", 5, 0);
        article(TEEN_HIT, "TEEN", "PUBLIC", 1, 50_000);
        article(ADULT_HIT, "ADULT", "PUBLIC", 1, 90_000);
        article(UNLISTED, "GENERAL", "UNLISTED", 1, 90_000);
        refreshScores();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void recentEngagementOutranksAnOldTotal() {
        assertThat(ids(page("trending", null, 20, ContentRating.GENERAL, null)))
                .containsExactly(RECENT, OLD_HIT, LAST_YEAR, BRAND_NEW);
    }

    @Test
    void currentDailyInterestLetsOlderWorksResurfaceAndIgnoresExpiredDays() {
        jdbc.update("INSERT INTO content.article_view_daily(article_id, viewed_on, view_count) VALUES (?, ?, ?)",
                OLD_HIT, java.sql.Date.valueOf(FeedTestClock.INSTANCE.today()), 50);
        jdbc.update("INSERT INTO content.article_view_daily(article_id, viewed_on, view_count) VALUES (?, ?, ?)",
                BRAND_NEW, java.sql.Date.valueOf(FeedTestClock.INSTANCE.today().minusDays(31)), 100000);
        refreshScores();
        assertThat(ids(page("trending", null, 20, ContentRating.GENERAL, null))).startsWith(OLD_HIT);
        assertThat(ids(page("latest", null, 20, ContentRating.GENERAL, null))).startsWith(BRAND_NEW);
    }

    @Test
    void shuffledDiscoveryCanTraverseBeyondTheFormerThreeHundredWorkPool() {
        jdbc.update("""
                INSERT INTO content.article(id, author_id, article_type, status, visibility, title, summary, body_html, content_rating, published_at)
                SELECT 9741000+n, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Discovery ' || n, '', '', 'GENERAL', ?
                FROM generate_series(1,400) n
                """, AUTHOR, Timestamp.from(T0.minusSeconds(800 * 86400L)));
        refreshScores();
        var seen = new java.util.HashSet<Long>();
        ContentFeedView.Page current = page("trending", null, 50, ContentRating.GENERAL, 42L);
        for (int index = 0; index < 12; index++) {
            for (long id : ids(current)) assertThat(seen.add(id)).isTrue();
            if (!current.hasMore()) break;
            current = page("trending", current.nextCursor(), 50, ContentRating.GENERAL, null);
        }
        assertThat(current.hasMore()).isFalse();
        assertThat(seen).hasSize(404);
    }

    @Test
    void bandBoundaryPaginationProducesIdenticalOrderAcrossDifferentPageSizes() {
        jdbc.update("""
                INSERT INTO content.article(id, author_id, article_type, status, visibility, title, summary, body_html, content_rating, published_at)
                SELECT 9742000 + n, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Band ' || n, '', '', 'GENERAL', ?
                FROM generate_series(1, 230) n
                """, AUTHOR, Timestamp.from(T0.minusSeconds(800 * 86400L)));
        refreshScores();

        List<Long> by37 = collectAll(37, 1337L);
        List<Long> by50 = collectAll(50, 1337L);
        List<Long> by25 = collectAll(25, 1337L);

        assertThat(by37).hasSize(234).doesNotHaveDuplicates();
        assertThat(by50).isEqualTo(by37);
        assertThat(by25).isEqualTo(by37);
    }

    @Test
    void exactBandSizeCatalogTerminatesCleanlyWithoutEmptyTrailingPage() {
        // 4 existing GENERAL articles + 196 = 200 (exact SHUFFLE_BAND_SIZE)
        jdbc.update("""
                INSERT INTO content.article(id, author_id, article_type, status, visibility, title, summary, body_html, content_rating, published_at)
                SELECT 9743000 + n, ?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'ExactBand ' || n, '', '', 'GENERAL', ?
                FROM generate_series(1, 196) n
                """, AUTHOR, Timestamp.from(T0.minusSeconds(800 * 86400L)));
        refreshScores();

        List<Long> visited = new ArrayList<>();
        ContentFeedView.Page current = page("trending", null, 50, ContentRating.GENERAL, 99L);
        int pages = 0;
        while (true) {
            pages++;
            assertThat(current.items()).isNotEmpty();
            visited.addAll(ids(current));
            if (!current.hasMore()) break;
            current = page("trending", current.nextCursor(), 50, ContentRating.GENERAL, null);
        }
        assertThat(pages).isEqualTo(4);
        assertThat(current.nextCursor()).isNull();
        assertThat(visited).hasSize(200).doesNotHaveDuplicates();
    }

    @Test
    void legacyT2TrendingCursorsAndMalformedBandCursorsAreRejected() {
        String legacyT2 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("t2|ALL|none|-1.25|42|" + RECENT + "|" + FeedTestClock.INSTANCE.today())
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThatThrownBy(() -> page("trending", legacyT2, 20, ContentRating.GENERAL, null))
                .isInstanceOf(BusinessException.class);

        String halfBandT3 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("t3|ALL|none|-1.25|42|" + RECENT + "|" + FeedTestClock.INSTANCE.today() + "|5.5|none")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThatThrownBy(() -> page("trending", halfBandT3, 20, ContentRating.GENERAL, null))
                .isInstanceOf(BusinessException.class);
    }

    private List<Long> collectAll(int pageSize, long seed) {
        List<Long> visited = new ArrayList<>();
        ContentFeedView.Page current = page("trending", null, pageSize, ContentRating.GENERAL, seed);
        for (int guard = 0; guard < 30; guard++) {
            visited.addAll(ids(current));
            if (!current.hasMore()) break;
            current = page("trending", current.nextCursor(), pageSize, ContentRating.GENERAL, null);
        }
        assertThat(current.hasMore()).isFalse();
        return visited;
    }

    @Test
    void latestCursorKeepsTheDatabaseTimestampPrecision() {
        Timestamp published = Timestamp.from(Instant.parse("2026-06-20T12:34:56.123456Z"));
        jdbc.update("UPDATE content.article SET published_at = ? WHERE id IN (?, ?)", published, RECENT, BRAND_NEW);
        var first = page("latest", null, 1, ContentRating.GENERAL, null);
        var second = page("latest", first.nextCursor(), 1, ContentRating.GENERAL, null);
        assertThat(ids(first)).containsExactly(BRAND_NEW);
        assertThat(ids(second)).containsExactly(RECENT);
    }

    /** 按累计播放量排序已经下线（频道「热门」也改用热度）：不认这个排序，而不是悄悄换成别的。 */
    @Test
    void theRetiredAllTimeViewsSortIsRejected() {
        assertThatThrownBy(() -> page("popular", null, 20, ContentRating.GENERAL, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void pagingThroughTrendingVisitsEveryWorkOnceInOrder() {
        assertThat(walk(null, ContentRating.GENERAL)).containsExactly(RECENT, OLD_HIT, LAST_YEAR, BRAND_NEW);
    }

    @Test
    void neverRecommendsAWorkAboveTheViewersRating() {
        assertThat(walk(null, ContentRating.GENERAL)).doesNotContain(TEEN_HIT, ADULT_HIT, UNLISTED);
        assertThat(walk(42L, ContentRating.GENERAL)).doesNotContain(TEEN_HIT, ADULT_HIT, UNLISTED);

        assertThat(walk(null, ContentRating.TEEN)).contains(TEEN_HIT).doesNotContain(ADULT_HIT, UNLISTED);
        assertThat(walk(42L, ContentRating.TEEN)).contains(TEEN_HIT).doesNotContain(ADULT_HIT, UNLISTED);

        assertThat(walk(null, ContentRating.ADULT)).startsWith(ADULT_HIT, TEEN_HIT).doesNotContain(UNLISTED);
        // 分级缺失按最严处理
        assertThat(walk(null, null)).doesNotContain(TEEN_HIT, ADULT_HIT);
    }

    @Test
    void aShuffleIsRepeatableForItsSeedAndCanBePagedThrough() {
        List<Long> onePage = ids(page("trending", null, 20, ContentRating.GENERAL, 42L));
        // 同一个种子：一次取完和一条条翻，顺序一致
        assertThat(walk(42L, ContentRating.GENERAL)).isEqualTo(onePage);
        assertThat(ids(page("trending", null, 20, ContentRating.GENERAL, 42L))).isEqualTo(onePage);
        // 打乱的是同一批作品，不多不少
        assertThat(onePage).containsExactlyInAnyOrder(RECENT, OLD_HIT, LAST_YEAR, BRAND_NEW);
        // 换一个种子，换一个顺序
        assertThat(ids(page("trending", null, 20, ContentRating.GENERAL, 7L))).isNotEqualTo(onePage);
    }

    @Test
    void theShuffleSeedTravelsInTheCursorAndCannotBeSwapped() {
        ContentFeedView.Page first = page("trending", null, 1, ContentRating.GENERAL, 42L);
        // 翻页只带游标就接着同一个顺序
        ContentFeedView.Page second = page("trending", first.nextCursor(), 1, ContentRating.GENERAL, null);
        assertThat(ids(second)).containsExactly(walk(42L, ContentRating.GENERAL).get(1));
        // 游标说种子是 42，请求却说 7：拒绝，而不是猜
        assertThatThrownBy(() -> page("trending", first.nextCursor(), 1, ContentRating.GENERAL, 7L))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void onlyTheTrendingSortCanBeShuffledAndCursorsDoNotCrossSorts() {
        assertThatThrownBy(() -> page("latest", null, 20, ContentRating.GENERAL, 1L)).isInstanceOf(BusinessException.class);

        String trendingCursor = page("trending", null, 1, ContentRating.GENERAL, null).nextCursor();
        String latestCursor = page("latest", null, 1, ContentRating.GENERAL, null).nextCursor();
        assertThatThrownBy(() -> page("latest", trendingCursor, 1, ContentRating.GENERAL, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> page("trending", latestCursor, 1, ContentRating.GENERAL, null)).isInstanceOf(BusinessException.class);
    }

    @Test
    void theFirstTrendingPageIsCachedPerRating() {
        assertThat(ContentFeedQueryService.cacheKey(null, "trending", 20, ContentRating.GENERAL, null))
                .isNotEqualTo(ContentFeedQueryService.cacheKey(null, "trending", 20, ContentRating.TEEN, null))
                .isNotEqualTo(ContentFeedQueryService.cacheKey(null, "latest", 20, ContentRating.GENERAL, null));
    }

    @Test
    void visibilityRevocationAndNewEngagementAffectFreshRankedReads() {
        jdbc.update("UPDATE content.article_stat SET view_count = 1000000 WHERE article_id = ?", BRAND_NEW);
        refreshScores();
        assertThat(ids(page("trending", null, 20, ContentRating.GENERAL, null))).startsWith(BRAND_NEW);
        jdbc.update("UPDATE content.article SET visibility = 'UNLISTED' WHERE id = ?", BRAND_NEW);
        assertThat(ids(page("trending", null, 20, ContentRating.GENERAL, null))).doesNotContain(BRAND_NEW);
        jdbc.update("UPDATE identity.user_account SET status = 0 WHERE id = ?", AUTHOR);
        assertThat(ids(page("trending", null, 20, ContentRating.GENERAL, null))).isEmpty();
    }

    private void refreshScores() {
        scoreAdapter.refreshAll(FeedTestClock.INSTANCE.today());
    }

    private List<Long> walk(Long seed, ContentRating rating) {
        List<Long> visited = new ArrayList<>();
        ContentFeedView.Page current = page("trending", null, 1, rating, seed);
        visited.addAll(ids(current));
        while (current.hasMore()) {
            current = page("trending", current.nextCursor(), 1, rating, null);
            visited.addAll(ids(current));
            assertThat(visited).hasSizeLessThanOrEqualTo(ALL.size());
        }
        return visited;
    }

    private ContentFeedView.Page page(String sort, String cursor, int size, ContentRating rating, Long seed) {
        return service.getFeed(null, sort, cursor, size, rating, null, seed);
    }

    private static List<Long> ids(ContentFeedView.Page page) {
        return page.items().stream().map(item -> Long.parseLong(item.id())).toList();
    }

    private void article(long id, String rating, String visibility, int daysBeforeT0, long views) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, summary, body_html,
                                             content_rating, published_at)
                VALUES (?, ?, 'LITERATURE', 'PUBLISHED', ?, ?, '', '', ?, ?)
                """, id, AUTHOR, visibility, "trending " + id, rating,
                Timestamp.from(T0.minusSeconds(daysBeforeT0 * 86_400L)));
        jdbc.update("INSERT INTO content.article_stat (article_id, view_count) VALUES (?, ?)", id, views);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", AUTHOR);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", AUTHOR);
    }
}
