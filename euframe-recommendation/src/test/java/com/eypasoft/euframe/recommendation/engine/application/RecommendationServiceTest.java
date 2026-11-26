package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.application.port.in.ContentFeatureQuery;
import com.eypasoft.euframe.content.application.port.in.ContentTagQuery;
import com.eypasoft.euframe.content.application.port.in.GetContentFeedUseCase;
import com.eypasoft.euframe.content.application.port.in.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.application.query.ContentTagView;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.application.query.ContentFeatures;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecommendationViewer;
import com.eypasoft.euframe.recommendation.engine.application.port.out.HomeFeedStatPort;
import com.eypasoft.euframe.recommendation.engine.application.port.out.RecommendationSessionStore;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationPage;
import com.eypasoft.euframe.recommendation.engine.domain.RankingWeights;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationReason;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationSession;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import com.eypasoft.euframe.recommendation.engine.domain.UserSignals;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 推荐的会话与翻页：谁走热度、会话什么时候建、翻页不重算、分级变了要重排、换一换就换一份；
 * 每张卡片的推荐理由，以及曝光只在第一次给他看时按理由计数。
 */
class RecommendationServiceTest {
    private static final long USER = 7;
    private static final Instant NOW = Instant.parse("2026-09-25T00:00:00Z");

    private final FakeTrendingFeed trending = new FakeTrendingFeed();
    private final FakeCards cards = new FakeCards();
    private final FakePrivacy privacy = new FakePrivacy();
    private final InMemorySessions sessions = new InMemorySessions();
    private final InMemoryStats stats = new InMemoryStats();
    private final SignalCollector signals = mock(SignalCollector.class);
    private final RecommendationPipeline pipeline = mock(RecommendationPipeline.class);
    private final ContentFeatureQuery features = mock(ContentFeatureQuery.class);
    private final ContentTagQuery tags = mock(ContentTagQuery.class);
    private RecommendationService service;

    @BeforeEach
    void setUp() {
        when(signals.collect(USER)).thenReturn(new UserSignals(USER, List.of(), Set.of()));
        when(pipeline.recommend(any(), any(), anyLong(), any(), anyInt(), any(), any(), any())).thenReturn(ranked(1, 45));
        BusinessClock clock = fixedClock();
        service = new RecommendationService(trending, cards, privacy, signals, pipeline, sessions,
                new RecommendationReasons(features, tags), clock, features,
                RuntimeSettingsProvider.DEFAULTS);
    }

    @Test
    void scopeIsPassedToAnonymousAndNonPersonalizedFeeds() {
        ContentScope scope = new ContentScope(ArticleType.GAME, "visual-novels");
        service.page(RecommendationViewer.guest(ContentRating.GENERAL), null, 20, null, scope);
        assertThat(trending.lastType).isEqualTo("GAME");
        assertThat(trending.lastCategory).isEqualTo("visual-novels");
        privacy.setting = new PrivacySetting(true, false);
        service.page(member(ContentRating.TEEN), null, 20, null, scope);
        assertThat(trending.lastType).isEqualTo("GAME");
        assertThat(trending.lastCategory).isEqualTo("visual-novels");
        verifyNoInteractions(signals, pipeline, features);
    }

    @Test
    void switchingScopesPreservesPaginationAndRejectsForeignCursors() {
        ContentScope scope = new ContentScope(ArticleType.VIDEO, "animations");
        when(features.features(any(), any(), eq(scope))).thenAnswer(invocation -> {
            Collection<Long> ids = invocation.getArgument(0);
            Map<Long, ContentFeatures> visible = new HashMap<>();
            ids.forEach(id -> visible.put(id, new ContentFeatures(id, 2, ArticleType.VIDEO, NOW, List.of())));
            return visible;
        });
        RecommendationPage home = service.page(member(ContentRating.GENERAL), null, 5, 10L);
        RecommendationPage section = service.page(member(ContentRating.GENERAL), null, 5, 11L, scope);
        RecommendationPage homeNext = service.page(member(ContentRating.GENERAL), home.nextCursor(), 5, null);
        RecommendationPage sectionNext = service.page(member(ContentRating.GENERAL), section.nextCursor(), 5, null, scope);
        assertThat(ids(homeNext)).containsExactlyElementsOf(range(6, 10));
        assertThat(ids(sectionNext)).containsExactlyElementsOf(range(6, 10));
        verify(pipeline, times(2)).recommend(any(), any(), anyLong(), any(), anyInt(), any(), any(), any());
        assertThatThrownBy(() -> service.page(member(ContentRating.GENERAL), home.nextCursor(), 5, null, scope))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.page(member(ContentRating.GENERAL), section.nextCursor(), 5, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void cachedWorksMovedOutOfTheCategoryAreSkippedWithoutLeavingAnEmptyFirstPage() {
        ContentScope scope = new ContentScope(ArticleType.VIDEO, "animations");
        when(features.features(any(), any(), eq(scope))).thenAnswer(invocation -> {
            Collection<Long> ids = invocation.getArgument(0);
            Map<Long, ContentFeatures> visible = new HashMap<>();
            ids.stream().filter(id -> id > 5).forEach(id -> visible.put(id,
                    new ContentFeatures(id, 2, ArticleType.VIDEO, NOW, List.of())));
            return visible;
        });
        RecommendationPage first = service.page(member(ContentRating.GENERAL), null, 5, 10L, scope);
        assertThat(ids(first)).containsExactlyElementsOf(range(6, 10));
        RecommendationPage next = service.page(member(ContentRating.GENERAL), first.nextCursor(), 5, null, scope);
        assertThat(ids(next)).containsExactlyElementsOf(range(11, 15));
        assertThat(sessions.exposed).doesNotContain(1L, 2L, 3L, 4L, 5L);
    }

    @Test
    void guestsGetTheTrendingFeedAndNoPersonalDataIsTouched() {
        RecommendationPage page = service.page(RecommendationViewer.guest(ContentRating.GENERAL), null, 20, 99L);

        assertThat(page.personalized()).isFalse();
        assertThat(page.reasons()).isEmpty();
        // 打乱的种子原样带回：前端重新验证第一页时还是这个顺序
        assertThat(page.seed()).isEqualTo(99L);
        assertThat(trending.lastSeed).isEqualTo(99L);
        assertThat(trending.lastRating).isEqualTo(ContentRating.GENERAL);
        verifyNoInteractions(signals, pipeline);
        assertThat(sessions.saved).isEmpty();
        assertThat(stats.impressions).isEmpty();
    }

    @Test
    void anonymousDiscoveryReceivesAStableDailySeedWithoutReadingPersonalSignals() {
        var first = service.page(RecommendationViewer.guest(ContentRating.GENERAL), null, 20, null);
        var again = service.page(RecommendationViewer.guest(ContentRating.GENERAL), null, 20, null);
        assertThat(first.seed()).isPositive().isEqualTo(again.seed());
        verifyNoInteractions(signals, pipeline);
    }

    @Test
    void membersWhoTurnedPersonalisationOffGetExactlyWhatGuestsGet() {
        privacy.setting = new PrivacySetting(true, false);

        RecommendationPage page = service.page(member(ContentRating.TEEN), null, 20, null);

        assertThat(page.personalized()).isFalse();
        assertThat(trending.lastRating).isEqualTo(ContentRating.TEEN);
        // 关掉个性化：不读他的行为、不记曝光——规定要求的是「不针对个人特征」
        verifyNoInteractions(signals, pipeline);
        assertThat(sessions.exposed).isEmpty();
        assertThat(stats.impressions).isEmpty();
    }

    @Test
    void theFirstPageBuildsASessionThatLaterPagesSliceWithoutRecomputing() {
        RecommendationPage first = service.page(member(ContentRating.GENERAL), null, 20, null);
        RecommendationPage second = service.page(member(ContentRating.GENERAL), first.nextCursor(), 20, null);
        RecommendationPage last = service.page(member(ContentRating.GENERAL), second.nextCursor(), 20, null);

        assertThat(first.personalized()).isTrue();
        assertThat(first.seed()).isPositive();
        assertThat(ids(first)).containsExactlyElementsOf(range(1, 20));
        assertThat(ids(second)).containsExactlyElementsOf(range(21, 40));
        assertThat(ids(last)).containsExactlyElementsOf(range(41, 45));
        assertThat(last.hasMore()).isFalse();
        assertThat(last.nextCursor()).isNull();
        verify(pipeline, times(1)).recommend(any(), any(), anyLong(), any(), anyInt(), any(), any(), any());
        assertThat(sessions.exposed).isEmpty();
        assertThat(second.batchId()).isEqualTo(first.batchId());
        assertThat(last.batchId()).isEqualTo(first.batchId());
    }

    @Test
    void revalidatingTheFirstPageWithItsSeedReturnsTheSameBatch() {
        RecommendationPage first = service.page(member(ContentRating.GENERAL), null, 20, null);

        RecommendationPage again = service.page(member(ContentRating.GENERAL), null, 20, first.seed());

        assertThat(ids(again)).isEqualTo(ids(first));
        verify(pipeline, times(1)).recommend(any(), any(), anyLong(), any(), anyInt(), any(), any(), any());
    }

    @Test
    void anotherSeedIsAnotherSession() {
        service.page(member(ContentRating.GENERAL), null, 20, 5L);
        service.page(member(ContentRating.GENERAL), null, 20, 6L);

        verify(pipeline).recommend(any(), eq(ContentRating.GENERAL), eq(5L), any(), anyInt(), any(), eq(RankingWeights.DEFAULT), eq(ContentScope.ALL));
        verify(pipeline).recommend(any(), eq(ContentRating.GENERAL), eq(6L), any(), anyInt(), any(), eq(RankingWeights.DEFAULT), eq(ContentScope.ALL));
        assertThat(sessions.find(USER)).map(RecommendationSession::seed).contains(6L);
    }

    @Test
    void anExpiredSessionIsRebuiltUnderTheSameSeedAndServedFromTheTop() {
        RecommendationPage first = service.page(member(ContentRating.GENERAL), null, 20, 5L);
        sessions.current.clear();
        // 重排出来的是另一串（刚才那 20 部已记为曝光，被挪到了后面）
        when(pipeline.recommend(any(), any(), anyLong(), any(), anyInt(), any(), any(), any())).thenReturn(ranked(100, 130));

        RecommendationPage next = service.page(member(ContentRating.GENERAL), first.nextCursor(), 20, null);

        assertThat(ids(next)).containsExactlyElementsOf(range(100, 119));
        assertThat(next.batchId()).isNotEqualTo(first.batchId());
        verify(pipeline, times(2)).recommend(any(), any(), eq(5L), any(), anyInt(), any(), any(), any());
    }

    @Test
    void aSessionRankedUnderAnotherRatingIsNeverReused() {
        RecommendationPage first = service.page(member(ContentRating.GENERAL), null, 20, 5L);

        service.page(member(ContentRating.TEEN), first.nextCursor(), 20, null);

        verify(pipeline).recommend(any(), eq(ContentRating.TEEN), eq(5L), any(), anyInt(), any(), any(), any());
    }

    @Test
    void worksTheViewerCanNoLongerSeeAreSkippedAndNotCountedAsShown() {
        cards.hidden.add(3L);

        RecommendationPage first = service.page(member(ContentRating.GENERAL), null, 5, null);

        assertThat(ids(first)).containsExactly(1L, 2L, 4L, 5L, 6L);
        assertThat(first.reasons()).extracting(RecommendationPage.Reason::articleId).containsExactly(1L, 2L, 4L, 5L, 6L);
        assertThat(sessions.exposed).doesNotContain(3L);
        assertThat(stats.impressions).isEmpty();
    }

    @Test
    void everyCardSaysWhyAndNamesWhatTheReasonPointsAt() {
        when(pipeline.recommend(any(), any(), anyLong(), any(), anyInt(), any(), any(), any())).thenReturn(List.of(
                recommended(1, RecallChannel.SIMILAR, 900L),
                recommended(2, RecallChannel.INTEREST, 5L),
                recommended(3, RecallChannel.FOLLOWING, null),
                recommended(4, RecallChannel.TITLE, 901L)));
        when(features.bareTitles(Set.of(900L, 901L), ContentRating.GENERAL)).thenReturn(Map.of(900L, "第一话"));
        when(tags.canonicalTags(Set.of(5L))).thenReturn(Map.of(5L, new ContentTagView.TagRef(5, "暮光")));

        RecommendationPage page = service.page(member(ContentRating.GENERAL), null, 20, null);

        // 901 号他现在看不到了：理由照给，只是不提名字
        assertThat(page.reasons()).containsExactly(
                new RecommendationPage.Reason(1, RecallChannel.SIMILAR, "第一话"),
                new RecommendationPage.Reason(2, RecallChannel.INTEREST, "暮光"),
                new RecommendationPage.Reason(3, RecallChannel.FOLLOWING, null),
                new RecommendationPage.Reason(4, RecallChannel.TITLE, null));
    }

    @Test
    void fetchingAndRevalidatingRecommendationsDoNotCountUnseenCardsAsImpressions() {
        when(pipeline.recommend(any(), any(), anyLong(), any(), anyInt(), any(), any(), any())).thenReturn(List.of(
                recommended(1, RecallChannel.INTEREST, null),
                recommended(2, RecallChannel.INTEREST, null),
                recommended(3, RecallChannel.TRENDING, null)));

        RecommendationPage first = service.page(member(ContentRating.GENERAL), null, 20, null);
        // 失焦回来重新验证第一页：还是那三部，不再算曝光
        service.page(member(ContentRating.GENERAL), null, 20, first.seed());

        assertThat(stats.impressions).isEmpty();
        assertThat(sessions.exposed).isEmpty();
    }

    @Test
    void theCursorAlreadyNamesItsSeedSoAConflictingSeedIsRejected() {
        RecommendationPage first = service.page(member(ContentRating.GENERAL), null, 20, 5L);

        assertThatThrownBy(() -> service.page(member(ContentRating.GENERAL), first.nextCursor(), 20, 6L))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.page(member(ContentRating.GENERAL), "not-a-cursor", 20, null))
                .isInstanceOf(BusinessException.class);
        verify(pipeline, never()).recommend(any(), any(), eq(6L), any(), anyInt(), any(), any(), any());
    }

    private static RecommendationViewer member(ContentRating rating) {
        return RecommendationViewer.member(USER, rating);
    }

    private static RecommendedArticle recommended(long id, RecallChannel channel, Long evidenceId) {
        return new RecommendedArticle(id, new RecommendationReason(channel, evidenceId));
    }

    /** from ~ to 号，都是兴趣一路推的 */
    private static List<RecommendedArticle> ranked(long from, long to) {
        return LongStream.rangeClosed(from, to).mapToObj(id -> recommended(id, RecallChannel.INTEREST, null)).toList();
    }

    private static List<Long> ids(RecommendationPage page) {
        return page.items().stream().map(item -> Long.parseLong(item.id())).toList();
    }

    private static List<Long> range(long from, long to) {
        return LongStream.rangeClosed(from, to).boxed().toList();
    }

    static ContentFeedView.Item card(long id) {
        return new ContentFeedView.Item(Long.toString(id), "1", null, "作品 " + id, "", null, null,
                new ContentFeedView.StatisticsView(0, 0, 0, 0), NOW, List.of(), null);
    }

    private static BusinessClock fixedClock() {
        return new BusinessClock() {
            @Override public Instant now() { return NOW; }
            @Override public LocalDate today() { return LocalDate.of(2026, 9, 25); }
            @Override public Instant startOfDay(LocalDate date) { return NOW; }
        };
    }

    private static final class FakeTrendingFeed implements GetContentFeedUseCase {
        Long lastSeed;
        ContentRating lastRating;
        String lastType;
        String lastCategory;

        @Override
        public ContentFeedView.Page getFeed(String type, String sort, String cursor, int size,
                                            ContentRating viewerRating, String category, Long seed) {
            assertThat(sort).isEqualTo("trending");
            lastSeed = seed;
            lastRating = viewerRating;
            lastType = type;
            lastCategory = category;
            return new ContentFeedView.Page(List.of(card(900)), "trending-cursor", true, size);
        }
    }

    private static final class FakeCards implements ListContentByIdsUseCase {
        final Set<Long> hidden = new HashSet<>();

        @Override
        public List<ContentFeedView.Item> listVisible(List<Long> articleIds, ContentRating viewerRating) {
            return articleIds.stream().filter(id -> !hidden.contains(id)).map(RecommendationServiceTest::card).toList();
        }
    }

    private static final class FakePrivacy implements ManagePrivacySettingUseCase {
        PrivacySetting setting = PrivacySetting.DEFAULT;

        @Override
        public PrivacySetting settingOf(long userId) {
            return setting;
        }

        @Override
        public PrivacySetting update(long userId, PrivacySetting next) {
            setting = next;
            return next;
        }
    }

    private static final class InMemorySessions implements RecommendationSessionStore {
        final Map<ContentScope, RecommendationSession> current = new HashMap<>();
        final List<RecommendationSession> saved = new ArrayList<>();
        final List<Long> exposed = new ArrayList<>();
        final Map<Long, Instant> exposedAt = new HashMap<>();
        final Set<Long> clicked = new HashSet<>();

        @Override
        public Optional<RecommendationSession> find(long userId, ContentScope scope) {
            return Optional.ofNullable(current.get(scope));
        }

        @Override
        public void save(long userId, RecommendationSession session) {
            current.put(session.scope(), session);
            saved.add(session);
        }

        @Override
        public Set<Long> recentlyExposed(long userId) {
            return exposedAt.keySet();
        }

        @Override
        public Set<Long> markExposed(long userId, Collection<Long> articleIds) {
            exposed.addAll(articleIds);
            Set<Long> firstShown = new HashSet<>();
            articleIds.forEach(id -> {
                if (exposedAt.put(id, NOW) == null) firstShown.add(id);
            });
            return firstShown;
        }

        @Override
        public boolean markClicked(long userId, long articleId) {
            return exposedAt.containsKey(articleId) && clicked.add(articleId);
        }
    }

    private static final class InMemoryStats implements HomeFeedStatPort {
        final Map<RecallChannel, Integer> impressions = new EnumMap<>(RecallChannel.class);

        @Override
        public void addImpressions(LocalDate day, Map<RecallChannel, Integer> counts) {
            counts.forEach((reason, count) -> impressions.merge(reason, count, Integer::sum));
        }

        @Override
        public void addClick(LocalDate day, RecallChannel reason) { }

        @Override
        public List<DailyStat> find(LocalDate from, LocalDate to) {
            return List.of();
        }
    }
}
