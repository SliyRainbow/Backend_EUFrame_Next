package com.eypasoft.euframe.recommendation.history.application;

import com.eypasoft.euframe.content.api.query.ContentScope;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.api.ContentFeatureQuery;
import com.eypasoft.euframe.content.api.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.api.query.ContentFeatures;
import com.eypasoft.euframe.content.api.query.ContentFeedView;
import com.eypasoft.euframe.content.api.query.TagStatistics;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.recommendation.history.application.port.in.CoViewQuery;
import com.eypasoft.euframe.recommendation.history.application.port.out.ViewHistoryPort;
import com.eypasoft.euframe.recommendation.history.application.query.ViewHistoryView;
import com.eypasoft.euframe.recommendation.history.domain.HistoryPosition;
import com.eypasoft.euframe.recommendation.history.domain.ViewedArticle;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class ViewHistoryServiceTest {
    private static final long USER = 7;
    private static final Instant NOW = Instant.parse("2026-09-25T06:00:00Z");
    private static final Instant START_OF_TODAY = Instant.parse("2026-09-24T16:00:00Z");

    private final InMemoryHistory history = new InMemoryHistory();
    private final FakePrivacy privacy = new FakePrivacy();
    private final FakeContent content = new FakeContent();
    private final List<String> leases = new ArrayList<>();
    private final List<Long> evicted = new ArrayList<>();
    private final ViewHistoryService service = new ViewHistoryService(history, privacy, content, content, evicted::add, clock(),
            (name, lease, task) -> {
                leases.add(name);
                task.run();
                return true;
            }, 180);

    @Test
    void recordsAVisibleWorkWithTheStartOfTheBusinessDay() {
        assertThat(service.record(USER, 11, ContentRating.GENERAL)).isTrue();

        assertThat(history.upserts).containsExactly(new Upsert(USER, 11, NOW, START_OF_TODAY));
    }

    @Test
    void recordsNothingWhenHistoryIsPausedOrTheWorkIsOutOfReach() {
        content.invisible.add(12L);
        assertThat(service.record(USER, 12, ContentRating.GENERAL)).isFalse();

        privacy.setting = new PrivacySetting(false, true);
        assertThat(service.record(USER, 11, ContentRating.GENERAL)).isFalse();

        assertThat(history.upserts).isEmpty();
    }

    @Test
    void storedHistoryCanBeClearedEvenWhenNoWorkOnThePageIsVisible() {
        history.rows.add(viewed(3, 3));
        content.invisible.add(3L);
        var page = service.page(USER, null, 20, ContentRating.GENERAL);
        assertThat(page.entries()).isEmpty();
        assertThat(page.hasStoredEntries()).isTrue();
        assertThat(service.clear(USER)).isEqualTo(1);
        assertThat(service.page(USER, null, 20, ContentRating.GENERAL).hasStoredEntries()).isFalse();
    }

    @Test
    void aPageHidesWorksTheViewerCannotSeeButKeepsPagingPastThem() {
        history.rows.addAll(List.of(viewed(5, 5), viewed(4, 4), viewed(3, 3), viewed(2, 2), viewed(1, 1)));
        content.invisible.add(3L);

        ViewHistoryView.Page first = service.page(USER, null, 3, ContentRating.GENERAL);
        ViewHistoryView.Page second = service.page(USER, first.nextCursor(), 3, ContentRating.GENERAL);

        // 3 号看不到：第一页只剩两条，但游标照样落在 3 号那一行，第二页从 2 号接着给
        assertThat(ids(first)).containsExactly(5L, 4L);
        assertThat(first.hasMore()).isTrue();
        assertThat(ids(second)).containsExactly(2L, 1L);
        assertThat(second.hasMore()).isFalse();
        assertThat(second.nextCursor()).isNull();
    }

    @Test
    void filtersByTypeKeywordAndPaginatesFilteredResults() {
        content.define(10L, ArticleType.VIDEO, "Starry Night Trailer");
        content.define(9L, ArticleType.MUSIC, "Starry Night OST");
        content.define(8L, ArticleType.VIDEO, "Morning Walk");
        content.define(7L, ArticleType.VIDEO, "starry sky behind the scenes");
        content.define(6L, ArticleType.VIDEO, "Starry Finale");
        history.rows.addAll(List.of(
                viewed(10, 10), viewed(9, 9), viewed(8, 8), viewed(7, 7), viewed(6, 6)));

        // type filter only
        ViewHistoryView.Page videos = service.page(USER, null, 10, ContentRating.GENERAL, ArticleType.VIDEO, "   ");
        assertThat(ids(videos)).containsExactly(10L, 8L, 7L, 6L);
        assertThat(history.lastType).isEqualTo(ArticleType.VIDEO);
        assertThat(history.lastKeyword).isNull();

        // keyword filter only (trimmed, case-insensitive)
        ViewHistoryView.Page starry = service.page(USER, null, 10, ContentRating.GENERAL, null, "  STARRY  ");
        assertThat(ids(starry)).containsExactly(10L, 9L, 7L, 6L);
        assertThat(history.lastType).isNull();
        assertThat(history.lastKeyword).isEqualTo("STARRY");

        // combined type + keyword with cursor pagination
        ViewHistoryView.Page first = service.page(USER, null, 2, ContentRating.GENERAL, ArticleType.VIDEO, "starry");
        assertThat(ids(first)).containsExactly(10L, 7L);
        assertThat(first.hasMore()).isTrue();
        assertThat(first.nextCursor()).isNotNull();

        ViewHistoryView.Page second = service.page(USER, first.nextCursor(), 2, ContentRating.GENERAL, ArticleType.VIDEO, "starry");
        assertThat(ids(second)).containsExactly(6L);
        assertThat(second.hasMore()).isFalse();
        assertThat(second.nextCursor()).isNull();
    }

    @Test
    void forgettingHistoryDropsTheRecommendationsBuiltFromIt() {
        history.rows.addAll(List.of(viewed(2, 2), viewed(1, 1)));

        // 新记一条只让画像微调：不打断他正在翻的那一串
        service.record(USER, 11, ContentRating.GENERAL);
        assertThat(evicted).isEmpty();

        service.remove(USER, 1);
        // 没有这一条：什么也没删，也就不必重排
        service.remove(USER, 99);
        assertThat(evicted).containsExactly(USER);

        service.clear(USER);
        service.clear(USER);
        assertThat(evicted).containsExactly(USER, USER);
    }

    @Test
    void purgesExpiredHistoryInBatchesUntilNothingIsLeft() {
        history.expiredBatches.addAll(List.of(ViewHistoryService.PURGE_BATCH, ViewHistoryService.PURGE_BATCH, 17));

        service.purgeExpired();

        assertThat(history.purgeCutoffs).hasSize(3).containsOnly(NOW.minus(Duration.ofDays(180)));
        assertThat(leases).containsExactly("recommendation:view-history-retention");
    }

    @Test
    void coViewsPassesBoundedViewerAndHistoryLimits() {
        service.coViews(List.of(10L, 10L, 20L), USER, 500);

        assertThat(history.lastCoViewSeeds).containsExactly(10L, 20L);
        assertThat(history.lastCoViewViewerId).isEqualTo(USER);
        assertThat(history.lastViewersPerSeed).isEqualTo(ViewHistoryService.CO_VIEWERS_PER_SEED);
        assertThat(history.lastViewsPerViewer).isEqualTo(ViewHistoryService.CO_VIEWS_PER_VIEWER);
        assertThat(history.lastPerSeedLimit).isEqualTo(CoViewQuery.MAX_PER_SEED);
    }

    private static ViewedArticle viewed(long articleId, int minutesAgo) {
        return new ViewedArticle(articleId, NOW.minusSeconds(60L * (10 - minutesAgo)), 1);
    }

    private static List<Long> ids(ViewHistoryView.Page page) {
        return page.entries().stream().map(entry -> Long.parseLong(entry.content().id())).toList();
    }

    private static BusinessClock clock() {
        return new BusinessClock() {
            @Override public Instant now() { return NOW; }
            @Override public LocalDate today() { return LocalDate.of(2026, 9, 25); }
            @Override public Instant startOfDay(LocalDate date) { return START_OF_TODAY; }
        };
    }

    private record Upsert(long userId, long articleId, Instant viewedAt, Instant startOfToday) { }

    /** 与 JdbcViewHistoryAdapter 同一套排序与 keyset 语义。 */
    private final class InMemoryHistory implements ViewHistoryPort {
        final List<Upsert> upserts = new ArrayList<>();
        final List<ViewedArticle> rows = new ArrayList<>();
        final List<Integer> expiredBatches = new ArrayList<>();
        final List<Instant> purgeCutoffs = new ArrayList<>();
        ArticleType lastType;
        String lastKeyword;
        List<Long> lastCoViewSeeds;
        long lastCoViewViewerId;
        int lastViewersPerSeed;
        int lastViewsPerViewer;
        int lastPerSeedLimit;

        @Override
        public void upsert(long userId, long articleId, Instant viewedAt, Instant startOfToday) {
            upserts.add(new Upsert(userId, articleId, viewedAt, startOfToday));
        }

        @Override
        public List<ViewedArticle> findRecent(long userId, HistoryPosition after, int limit,
                                              ArticleType type, String keyword) {
            this.lastType = type;
            this.lastKeyword = keyword;
            String normalizedKeyword = keyword == null ? null : keyword.trim().toLowerCase(Locale.ROOT);
            if (normalizedKeyword != null && normalizedKeyword.isEmpty()) normalizedKeyword = null;
            String filterKeyword = normalizedKeyword;
            return rows.stream()
                    .filter(row -> after == null || row.lastViewedAt().isBefore(after.viewedAt())
                            || (row.lastViewedAt().equals(after.viewedAt()) && row.articleId() < after.articleId()))
                    .filter(row -> type == null || content.typeOf(row.articleId()) == type)
                    .filter(row -> filterKeyword == null
                            || content.titleOf(row.articleId()).toLowerCase(Locale.ROOT).contains(filterKeyword))
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean delete(long userId, long articleId) {
            return rows.removeIf(row -> row.articleId() == articleId);
        }

        @Override
        public int deleteAll(long userId) {
            int count = rows.size();
            rows.clear();
            return count;
        }

        @Override
        public int deleteViewedBefore(Instant cutoff, int batchSize) {
            purgeCutoffs.add(cutoff);
            return expiredBatches.isEmpty() ? 0 : expiredBatches.removeFirst();
        }

        @Override
        public List<CoViewQuery.CoView> findCoViews(Collection<Long> seedArticleIds, long viewerId,
                                                    int viewersPerSeed, int viewsPerViewer, int perSeedLimit) {
            this.lastCoViewSeeds = List.copyOf(seedArticleIds);
            this.lastCoViewViewerId = viewerId;
            this.lastViewersPerSeed = viewersPerSeed;
            this.lastViewsPerViewer = viewsPerViewer;
            this.lastPerSeedLimit = perSeedLimit;
            return List.of();
        }
    }

    private static final class FakePrivacy implements ManagePrivacySettingUseCase {
        PrivacySetting setting = PrivacySetting.DEFAULT;

        @Override public PrivacySetting settingOf(long userId) { return setting; }

        @Override public PrivacySetting update(long userId, PrivacySetting next) { return setting = next; }
    }

    private static final class FakeContent implements ContentFeatureQuery, ListContentByIdsUseCase {
        final Set<Long> invisible = new HashSet<>();
        final Map<Long, ArticleType> types = new HashMap<>();
        final Map<Long, String> titles = new HashMap<>();

        void define(long articleId, ArticleType type, String title) {
            types.put(articleId, type);
            titles.put(articleId, title);
        }

        ArticleType typeOf(long articleId) {
            return types.getOrDefault(articleId, ArticleType.VIDEO);
        }

        String titleOf(long articleId) {
            return titles.getOrDefault(articleId, "作品 " + articleId);
        }

        @Override
        public Map<Long, ContentFeatures> features(Collection<Long> ids, ContentRating rating, ContentScope scope) {
            return features(ids, rating);
        }

        @Override
        public Map<Long, ContentFeatures> features(Collection<Long> articleIds, ContentRating viewerRating) {
            return articleIds.stream().filter(id -> !invisible.contains(id))
                    .collect(Collectors.toMap(Function.identity(),
                            id -> new ContentFeatures(id, 1, typeOf(id), NOW, List.of())));
        }

        @Override
        public TagStatistics tagStatistics() {
            return new TagStatistics(0, Map.of());
        }

        @Override
        public Map<Long, String> bareTitles(Collection<Long> articleIds, ContentRating viewerRating) {
            return Map.of();
        }

        @Override
        public List<ContentFeedView.Item> listVisible(List<Long> articleIds, ContentRating viewerRating) {
            return articleIds.stream().filter(id -> !invisible.contains(id))
                    .map(id -> new ContentFeedView.Item(Long.toString(id), "1", typeOf(id), titleOf(id), "",
                            null, null, new ContentFeedView.StatisticsView(0, 0, 0, 0), NOW, List.of(), null))
                    .toList();
        }
    }
}
