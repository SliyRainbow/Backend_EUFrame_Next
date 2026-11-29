package com.eypasoft.euframe.recommendation.history.application;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.application.port.in.ContentFeatureQuery;
import com.eypasoft.euframe.content.application.port.in.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.application.query.ContentFeatures;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.application.query.TagStatistics;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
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
import java.util.HashSet;
import java.util.List;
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
    private static final class InMemoryHistory implements ViewHistoryPort {
        final List<Upsert> upserts = new ArrayList<>();
        final List<ViewedArticle> rows = new ArrayList<>();
        final List<Integer> expiredBatches = new ArrayList<>();
        final List<Instant> purgeCutoffs = new ArrayList<>();

        @Override
        public void upsert(long userId, long articleId, Instant viewedAt, Instant startOfToday) {
            upserts.add(new Upsert(userId, articleId, viewedAt, startOfToday));
        }

        @Override
        public List<ViewedArticle> findRecent(long userId, HistoryPosition after, int limit) {
            return rows.stream()
                    .filter(row -> after == null || row.lastViewedAt().isBefore(after.viewedAt())
                            || (row.lastViewedAt().equals(after.viewedAt()) && row.articleId() < after.articleId()))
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
                                                    int viewersPerSeed, int perSeedLimit) {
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

        @Override
        public Map<Long, ContentFeatures> features(Collection<Long> ids, ContentRating rating, ContentScope scope) {
            return features(ids, rating);
        }

        @Override
        public Map<Long, ContentFeatures> features(Collection<Long> articleIds, ContentRating viewerRating) {
            return articleIds.stream().filter(id -> !invisible.contains(id))
                    .collect(Collectors.toMap(Function.identity(),
                            id -> new ContentFeatures(id, 1, ArticleType.VIDEO, NOW, List.of())));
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
                    .map(id -> new ContentFeedView.Item(Long.toString(id), "1", ArticleType.VIDEO, "作品 " + id, "",
                            null, null, new ContentFeedView.StatisticsView(0, 0, 0, 0), NOW, List.of(), null))
                    .toList();
        }
    }
}
