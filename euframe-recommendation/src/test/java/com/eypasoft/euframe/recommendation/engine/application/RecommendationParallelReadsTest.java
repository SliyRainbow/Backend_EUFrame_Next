package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.concurrent.BoundedReadExecutors;
import com.eypasoft.euframe.common.concurrent.ParallelReads;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.ContentCandidateQuery;
import com.eypasoft.euframe.content.api.ContentFeatureQuery;
import com.eypasoft.euframe.content.api.ContentTagQuery;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.ContentFeatures;
import com.eypasoft.euframe.content.api.query.ContentScope;
import com.eypasoft.euframe.content.api.query.ContentTagView;
import com.eypasoft.euframe.content.api.query.ScoredContent;
import com.eypasoft.euframe.content.api.query.TagStatistics;
import com.eypasoft.euframe.content.api.query.TitleMatch;
import com.eypasoft.euframe.engagement.api.ArticleEngagementQuery;
import com.eypasoft.euframe.engagement.api.ArticleEngagementQuery.CoEngagement;
import com.eypasoft.euframe.engagement.api.ArticleEngagementQuery.Engagement;
import com.eypasoft.euframe.engagement.api.ArticleEngagementQuery.EngagementKind;
import com.eypasoft.euframe.engagement.api.CollectedArticleQuery;
import com.eypasoft.euframe.engagement.api.CollectedArticleQuery.CollectedArticle;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationPage;
import com.eypasoft.euframe.recommendation.engine.domain.AnchoredScore;
import com.eypasoft.euframe.recommendation.engine.domain.CandidatePool;
import com.eypasoft.euframe.recommendation.engine.domain.Interaction;
import com.eypasoft.euframe.recommendation.engine.domain.InteractionKind;
import com.eypasoft.euframe.recommendation.engine.domain.InterestProfile;
import com.eypasoft.euframe.recommendation.engine.domain.RankingWeights;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationReason;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import com.eypasoft.euframe.recommendation.engine.domain.UserSignals;
import com.eypasoft.euframe.recommendation.feedback.application.port.in.NegativeFeedbackQuery;
import com.eypasoft.euframe.recommendation.feedback.domain.NegativeFeedback;
import com.eypasoft.euframe.recommendation.history.application.port.in.CoViewQuery;
import com.eypasoft.euframe.recommendation.history.application.port.in.RecentViewsQuery;
import com.eypasoft.euframe.recommendation.history.domain.ViewedArticle;
import com.eypasoft.euframe.recommendation.interest.application.port.in.DeclaredInterestQuery;
import com.eypasoft.euframe.user.api.FollowDirectory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证推荐读取扇出在有界线程池上并发执行，且与串行执行输出完全一致；
 * 同时验证异常解包、兄弟任务取消以及解释服务无外层只读事务。
 */
class RecommendationParallelReadsTest {
    private static final Instant NOW = Instant.parse("2026-09-25T00:00:00Z");
    private static final long USER = 7L;

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        executor = new RecommendationReadExecutorConfig().recommendationReadExecutor(6, 16);
    }

    @AfterEach
    void tearDown() {
        executor.shutdown();
    }

    @Test
    void signalCollectorRunsAllSixQueriesConcurrentlyAndMatchesSequentialOutput() {
        CountDownLatch barrier = new CountDownLatch(6);
        Set<String> threads = ConcurrentHashMap.newKeySet();

        RecentViewsQuery views = (userId, limit) -> {
            awaitBarrier(barrier, threads);
            return List.of(new ViewedArticle(10L, NOW.minusSeconds(60), 2));
        };
        ArticleEngagementQuery engagements = new ArticleEngagementQuery() {
            @Override
            public List<Engagement> recentEngagements(long userId, int limit) {
                awaitBarrier(barrier, threads);
                return List.of(
                        new Engagement(11L, EngagementKind.LIKE, NOW.minusSeconds(30)),
                        new Engagement(12L, EngagementKind.COMMENT, NOW.minusSeconds(20)));
            }

            @Override
            public List<CoEngagement> coEngagements(Collection<Long> seedArticleIds, long viewerId, int perSeedLimit) {
                return List.of();
            }
        };
        CollectedArticleQuery collections = (userId, limit) -> {
            awaitBarrier(barrier, threads);
            return List.of(new CollectedArticle(13L, NOW.minusSeconds(10)));
        };
        FollowDirectory follows = (followerId, limit) -> {
            awaitBarrier(barrier, threads);
            return List.of(100L, 101L);
        };
        DeclaredInterestQuery declared = userId -> {
            awaitBarrier(barrier, threads);
            return Set.of(5L, 6L);
        };
        NegativeFeedbackQuery feedback = userId -> {
            awaitBarrier(barrier, threads);
            return new NegativeFeedback(Set.of(99L), Set.of(200L), Set.of(8L));
        };

        SignalCollector parallel = new SignalCollector(views, engagements, collections, follows, declared, feedback, executor);
        UserSignals parallelSignals = parallel.collect(USER);

        assertThat(threads).allSatisfy(name -> assertThat(name).startsWith("recommendation-read-"));

        SignalCollector sequential = new SignalCollector(
                (u, l) -> List.of(new ViewedArticle(10L, NOW.minusSeconds(60), 2)),
                new ArticleEngagementQuery() {
                    @Override
                    public List<Engagement> recentEngagements(long u, int l) {
                        return List.of(
                                new Engagement(11L, EngagementKind.LIKE, NOW.minusSeconds(30)),
                                new Engagement(12L, EngagementKind.COMMENT, NOW.minusSeconds(20)));
                    }

                    @Override
                    public List<CoEngagement> coEngagements(Collection<Long> seeds, long viewerId, int perSeed) {
                        return List.of();
                    }
                },
                (u, l) -> List.of(new CollectedArticle(13L, NOW.minusSeconds(10))),
                (f, l) -> List.of(100L, 101L),
                u -> Set.of(5L, 6L),
                u -> new NegativeFeedback(Set.of(99L), Set.of(200L), Set.of(8L)));
        UserSignals sequentialSignals = sequential.collect(USER);

        assertThat(parallelSignals).isEqualTo(sequentialSignals);
    }

    @Test
    void candidateRecallRunsIndependentQueriesConcurrentlyAndMatchesSequentialOutput() {
        // Pool size is 6, so 6 queries must reach the barrier concurrently before any completes.
        CountDownLatch barrier = new CountDownLatch(6);
        Set<String> threads = ConcurrentHashMap.newKeySet();

        ContentCandidateQuery candidateQuery = new StubCandidateQuery(barrier, threads);
        ArticleEngagementQuery engagementQuery = new ArticleEngagementQuery() {
            @Override
            public List<Engagement> recentEngagements(long userId, int limit) {
                return List.of();
            }

            @Override
            public List<CoEngagement> coEngagements(Collection<Long> seeds, long viewerId, int perSeedLimit) {
                awaitBarrier(barrier, threads);
                return List.of(new CoEngagement(10L, 20L, 3, 4, 4), new CoEngagement(10L, 21L, 2, 4, 5));
            }
        };
        CoViewQuery coViewQuery = (seeds, viewerId, perSeedLimit) -> {
            awaitBarrier(barrier, threads);
            return List.of(new CoViewQuery.CoView(10L, 22L, 4, 6, 6));
        };

        UserSignals signals = new UserSignals(USER,
                List.of(Interaction.of(10L, InteractionKind.LIKE, NOW)),
                Set.of(101L), Set.of(1L), NegativeFeedback.NONE);
        InterestProfile profile = new InterestProfile(Map.of(1L, 2.5), Map.of(), Map.of(), Map.of(10L, 3.0), Set.of());

        CandidateRecall parallelRecall = new CandidateRecall(candidateQuery, engagementQuery, coViewQuery, executor);
        CandidatePool parallelPool = parallelRecall.recall(signals, profile, ContentRating.GENERAL, NOW, ContentScope.ALL, 42L);

        assertThat(threads).allSatisfy(name -> assertThat(name).startsWith("recommendation-read-"));

        CountDownLatch open = new CountDownLatch(0);
        CandidateRecall sequentialRecall = new CandidateRecall(
                new StubCandidateQuery(open, ConcurrentHashMap.newKeySet()),
                new ArticleEngagementQuery() {
                    @Override
                    public List<Engagement> recentEngagements(long userId, int limit) {
                        return List.of();
                    }

                    @Override
                    public List<CoEngagement> coEngagements(Collection<Long> seeds, long viewerId, int perSeedLimit) {
                        return List.of(new CoEngagement(10L, 20L, 3, 4, 4), new CoEngagement(10L, 21L, 2, 4, 5));
                    }
                },
                (seeds, viewerId, perSeedLimit) -> List.of(new CoViewQuery.CoView(10L, 22L, 4, 6, 6)));
        CandidatePool sequentialPool = sequentialRecall.recall(signals, profile, ContentRating.GENERAL, NOW, ContentScope.ALL, 42L);

        assertThat(parallelPool.articleIds()).containsExactlyElementsOf(sequentialPool.articleIds());
        for (Long articleId : parallelPool.articleIds()) {
            assertThat(parallelPool.scoresOf(articleId)).isEqualTo(sequentialPool.scoresOf(articleId));
            for (RecallChannel channel : RecallChannel.values()) {
                assertThat(parallelPool.anchorOf(articleId, channel)).isEqualTo(sequentialPool.anchorOf(articleId, channel));
            }
        }
    }

    @Test
    void candidateRecallSimilarToRunsCoEngagementsAndCoViewsConcurrently() {
        CountDownLatch barrier = new CountDownLatch(2);
        Set<String> threads = ConcurrentHashMap.newKeySet();

        ArticleEngagementQuery engagements = new ArticleEngagementQuery() {
            @Override
            public List<Engagement> recentEngagements(long userId, int limit) {
                return List.of();
            }

            @Override
            public List<CoEngagement> coEngagements(Collection<Long> seeds, long viewerId, int perSeedLimit) {
                awaitBarrier(barrier, threads);
                return List.of(new CoEngagement(10L, 20L, 3, 4, 4));
            }
        };
        CoViewQuery coViews = (seeds, viewerId, perSeedLimit) -> {
            awaitBarrier(barrier, threads);
            return List.of(new CoViewQuery.CoView(10L, 20L, 2, 4, 4), new CoViewQuery.CoView(10L, 22L, 3, 5, 5));
        };

        CandidateRecall parallel = new CandidateRecall(new StubCandidateQuery(new CountDownLatch(0), ConcurrentHashMap.newKeySet()),
                engagements, coViews, executor);
        Map<Long, AnchoredScore> parallelResult = parallel.similarToAsync(Map.of(10L, 1.5), USER).join();

        CandidateRecall sequential = new CandidateRecall(new StubCandidateQuery(new CountDownLatch(0), ConcurrentHashMap.newKeySet()),
                new ArticleEngagementQuery() {
                    @Override
                    public List<Engagement> recentEngagements(long userId, int limit) {
                        return List.of();
                    }

                    @Override
                    public List<CoEngagement> coEngagements(Collection<Long> seeds, long viewerId, int perSeedLimit) {
                        return List.of(new CoEngagement(10L, 20L, 3, 4, 4));
                    }
                },
                (seeds, viewerId, perSeedLimit) -> List.of(
                        new CoViewQuery.CoView(10L, 20L, 2, 4, 4),
                        new CoViewQuery.CoView(10L, 22L, 3, 5, 5)));
        Map<Long, AnchoredScore> sequentialResult = sequential.similarToAsync(Map.of(10L, 1.5), USER).join();

        assertThat(parallelResult).isEqualTo(sequentialResult);
        assertThat(threads).allSatisfy(name -> assertThat(name).startsWith("recommendation-read-"));
    }

    @Test
    void recommendationPipelineLoadsEngagedFeaturesAndTagStatisticsConcurrently() {
        CountDownLatch barrier = new CountDownLatch(2);
        Set<String> threads = ConcurrentHashMap.newKeySet();

        ContentFeatureQuery features = new StubFeatureQuery(barrier, threads, 10L);
        StubCandidateQuery candidates = new StubCandidateQuery(new CountDownLatch(0), ConcurrentHashMap.newKeySet());
        CandidateRecall recall = new CandidateRecall(candidates, new EmptyEngagementQuery(), (s, v, p) -> List.of(), executor);
        RecommendationPipeline parallel = new RecommendationPipeline(features, recall, executor);

        UserSignals signals = new UserSignals(USER, List.of(Interaction.of(10L, InteractionKind.LIKE, NOW)), Set.of());
        List<RecommendedArticle> parallelRecs = parallel.recommend(signals, ContentRating.GENERAL, 7L, Set.of(), 20, NOW,
                RankingWeights.DEFAULT);

        RecommendationPipeline sequential = new RecommendationPipeline(
                new StubFeatureQuery(new CountDownLatch(0), ConcurrentHashMap.newKeySet(), -1L),
                new CandidateRecall(candidates, new EmptyEngagementQuery(), (s, v, p) -> List.of()));
        List<RecommendedArticle> sequentialRecs = sequential.recommend(signals, ContentRating.GENERAL, 7L, Set.of(), 20, NOW,
                RankingWeights.DEFAULT);

        assertThat(parallelRecs).isEqualTo(sequentialRecs);
        assertThat(threads).allSatisfy(name -> assertThat(name).startsWith("recommendation-read-"));
    }

    @Test
    void relatedContentCandidatesRunsIndependentReadsConcurrentlyWithoutPoolDeadlock() throws Exception {
        CountDownLatch barrier = new CountDownLatch(5);
        Set<String> threads = ConcurrentHashMap.newKeySet();

        ContentFeatureQuery features = new StubFeatureQuery(barrier, threads, -1L);
        ContentCandidateQuery candidateQuery = new StubCandidateQuery(barrier, threads);
        ArticleEngagementQuery engagements = new ArticleEngagementQuery() {
            @Override
            public List<Engagement> recentEngagements(long userId, int limit) {
                return List.of();
            }

            @Override
            public List<CoEngagement> coEngagements(Collection<Long> seeds, long viewerId, int perSeedLimit) {
                awaitBarrier(barrier, threads);
                return List.of(new CoEngagement(1L, 20L, 4, 5, 5));
            }
        };
        CoViewQuery coViews = (seeds, viewerId, perSeedLimit) -> {
            awaitBarrier(barrier, threads);
            return List.of(new CoViewQuery.CoView(1L, 22L, 3, 5, 5));
        };

        CandidateRecall parallelRecall = new CandidateRecall(candidateQuery, engagements, coViews, executor);
        RelatedContentCandidates parallel = new RelatedContentCandidates(features, candidateQuery, parallelRecall, executor);
        List<Long> parallelRanked = parallel.rankedFor(1L, ContentRating.GENERAL);

        CountDownLatch open = new CountDownLatch(0);
        ContentCandidateQuery seqCandidates = new StubCandidateQuery(open, ConcurrentHashMap.newKeySet());
        CandidateRecall seqRecall = new CandidateRecall(seqCandidates,
                new ArticleEngagementQuery() {
                    @Override
                    public List<Engagement> recentEngagements(long userId, int limit) {
                        return List.of();
                    }

                    @Override
                    public List<CoEngagement> coEngagements(Collection<Long> seeds, long viewerId, int perSeedLimit) {
                        return List.of(new CoEngagement(1L, 20L, 4, 5, 5));
                    }
                },
                (seeds, viewerId, perSeedLimit) -> List.of(new CoViewQuery.CoView(1L, 22L, 3, 5, 5)));
        RelatedContentCandidates sequential = new RelatedContentCandidates(
                new StubFeatureQuery(open, ConcurrentHashMap.newKeySet(), -1L),
                seqCandidates, seqRecall);
        List<Long> sequentialRanked = sequential.rankedFor(1L, ContentRating.GENERAL);

        assertThat(parallelRanked).isEqualTo(sequentialRanked).isNotEmpty();

        // Stress test concurrent callers on a 4-thread pool to prove no thread-pool starvation deadlock.
        ExecutorService smallPool = new RecommendationReadExecutorConfig().recommendationReadExecutor(4, 16);
        try {
            CandidateRecall smallRecall = new CandidateRecall(seqCandidates, new EmptyEngagementQuery(), (s, v, p) -> List.of(), smallPool);
            RelatedContentCandidates smallRelated = new RelatedContentCandidates(
                    new StubFeatureQuery(open, ConcurrentHashMap.newKeySet(), -1L),
                    seqCandidates, smallRecall, smallPool);
            try (ExecutorService callers = Executors.newFixedThreadPool(12)) {
                List<Future<List<Long>>> futures = new ArrayList<>();
                for (int i = 0; i < 12; i++) {
                    futures.add(callers.submit(() -> smallRelated.rankedFor(1L, ContentRating.GENERAL)));
                }
                for (Future<List<Long>> future : futures) {
                    assertThat(future.get(5, TimeUnit.SECONDS)).isNotEmpty();
                }
            }
        } finally {
            smallPool.shutdown();
        }
    }

    @Test
    void recommendationReasonsLoadsCanonicalTagsAndBareTitlesConcurrently() {
        CountDownLatch barrier = new CountDownLatch(2);
        Set<String> threads = ConcurrentHashMap.newKeySet();

        ContentFeatureQuery features = new StubFeatureQuery(new CountDownLatch(0), ConcurrentHashMap.newKeySet(), -1L) {
            @Override
            public Map<Long, String> bareTitles(Collection<Long> articleIds, ContentRating viewerRating) {
                awaitBarrier(barrier, threads);
                return Map.of(900L, "第一话");
            }
        };
        ContentTagQuery tags = tagIds -> {
            awaitBarrier(barrier, threads);
            return Map.of(5L, new ContentTagView.TagRef(5L, "暮光"));
        };

        List<RecommendedArticle> articles = List.of(
                new RecommendedArticle(1L, new RecommendationReason(RecallChannel.SIMILAR, 900L)),
                new RecommendedArticle(2L, new RecommendationReason(RecallChannel.INTEREST, 5L)));

        RecommendationReasons parallel = new RecommendationReasons(features, tags, executor);
        List<RecommendationPage.Reason> result = parallel.describe(articles, ContentRating.GENERAL);

        assertThat(result).containsExactly(
                new RecommendationPage.Reason(1L, RecallChannel.SIMILAR, "第一话"),
                new RecommendationPage.Reason(2L, RecallChannel.INTEREST, "暮光"));
        assertThat(threads).allSatisfy(name -> assertThat(name).startsWith("recommendation-read-"));
    }

    @Test
    void parallelReadsUnwrapsCompletionExceptionAndCancelsSiblings() {
        CompletableFuture<String> failing = ParallelReads.supply(() -> {
            throw new BusinessException(503, "上游不可用");
        }, executor);
        CompletableFuture<String> sibling = new CompletableFuture<>();

        assertThatThrownBy(() -> ParallelReads.awaitAll(failing, sibling))
                .isInstanceOf(BusinessException.class)
                .hasMessage("上游不可用");
        assertThat(sibling.isCancelled()).isTrue();
    }

    @Test
    void springConfigBindsRecommendationReadExecutorPropertiesAndShutsDownOnClose() {
        BoundedReadExecutors.BoundedReadExecutor[] captured = new BoundedReadExecutors.BoundedReadExecutor[1];
        new ApplicationContextRunner()
                .withUserConfiguration(RecommendationReadExecutorConfig.class)
                .withPropertyValues(
                        "app.recommendation.read-pool.size=4",
                        "app.recommendation.read-pool.queue-capacity=8")
                .run(context -> {
                    assertThat(context).hasBean(RecommendationReadExecutorConfig.BEAN_NAME);
                    ExecutorService bean = context.getBean(RecommendationReadExecutorConfig.BEAN_NAME, ExecutorService.class);
                    assertThat(bean).isInstanceOf(BoundedReadExecutors.BoundedReadExecutor.class);
                    BoundedReadExecutors.BoundedReadExecutor pool = (BoundedReadExecutors.BoundedReadExecutor) bean;
                    captured[0] = pool;
                    assertThat(pool.getCorePoolSize()).isEqualTo(4);
                    assertThat(pool.getMaximumPoolSize()).isEqualTo(4);
                    assertThat(pool.getQueueCapacity()).isEqualTo(8);
                    assertThat(pool.getThreadNamePrefix()).isEqualTo("recommendation-read-");
                    assertThat(pool.getRejectedExecutionHandler())
                            .isInstanceOf(ThreadPoolExecutor.CallerRunsPolicy.class);
                });
        assertThat(captured[0]).isNotNull();
        assertThat(captured[0].isShutdown()).isTrue();
    }

    @Test
    void recommendationExplanationServiceHasNoOuterTransactionalAnnotation() throws NoSuchMethodException {
        assertThat(RecommendationExplanationService.class.isAnnotationPresent(Transactional.class)).isFalse();
        Method interestProfile = RecommendationExplanationService.class.getMethod(
                "interestProfile", long.class, ContentRating.class);
        Method feedbackTargets = RecommendationExplanationService.class.getMethod(
                "feedbackTargets", long.class, long.class, ContentRating.class);
        assertThat(interestProfile.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(feedbackTargets.isAnnotationPresent(Transactional.class)).isFalse();
    }

    private static void awaitBarrier(CountDownLatch barrier, Set<String> threads) {
        threads.add(Thread.currentThread().getName());
        barrier.countDown();
        try {
            if (!barrier.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Expected concurrent execution, but barrier timed out with remaining="
                        + barrier.getCount());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while awaiting barrier", ex);
        }
    }

    private static class StubFeatureQuery implements ContentFeatureQuery {
        private final CountDownLatch barrier;
        private final Set<String> threads;
        private final long barrierArticleId;

        private StubFeatureQuery(CountDownLatch barrier, Set<String> threads, long barrierArticleId) {
            this.barrier = barrier;
            this.threads = threads;
            this.barrierArticleId = barrierArticleId;
        }

        @Override
        public Map<Long, ContentFeatures> features(Collection<Long> articleIds, ContentRating viewerRating) {
            if (barrierArticleId > 0 && articleIds.contains(barrierArticleId)) {
                awaitBarrier(barrier, threads);
            }
            Map<Long, ContentFeatures> result = new ConcurrentHashMap<>();
            for (Long id : articleIds) {
                result.put(id, new ContentFeatures(id, 100L + id, ArticleType.VIDEO, NOW, List.of(1L)));
            }
            return result;
        }

        @Override
        public Map<Long, ContentFeatures> features(Collection<Long> articleIds, ContentRating viewerRating, ContentScope scope) {
            return features(articleIds, viewerRating);
        }

        @Override
        public TagStatistics tagStatistics() {
            awaitBarrier(barrier, threads);
            return new TagStatistics(100, Map.of(1L, 10));
        }

        @Override
        public Map<Long, String> bareTitles(Collection<Long> articleIds, ContentRating viewerRating) {
            return Map.of();
        }
    }

    private static final class StubCandidateQuery implements ContentCandidateQuery {
        private final CountDownLatch barrier;
        private final Set<String> threads;

        private StubCandidateQuery(CountDownLatch barrier, Set<String> threads) {
            this.barrier = barrier;
            this.threads = threads;
        }

        @Override
        public List<ScoredContent> matchingTags(Map<Long, Double> tagWeights, ContentRating viewerRating,
                                                Collection<Long> excludedIds, int limit, ContentScope scope) {
            awaitBarrier(barrier, threads);
            return List.of(new ScoredContent(30L, 1.8));
        }

        @Override
        public List<ScoredContent> trending(ContentRating viewerRating, int limit, ContentScope scope) {
            awaitBarrier(barrier, threads);
            return List.of(new ScoredContent(40L, 9.0), new ScoredContent(41L, 8.0));
        }

        @Override
        public List<ScoredContent> discover(ContentRating viewerRating, Collection<Long> excludedIds,
                                            long seed, int limit, ContentScope scope) {
            awaitBarrier(barrier, threads);
            return List.of(new ScoredContent(50L, 1.0));
        }

        @Override
        public List<ScoredContent> publishedSince(Instant since, ContentRating viewerRating, int limit, ContentScope scope) {
            awaitBarrier(barrier, threads);
            return List.of(new ScoredContent(60L, 2.0));
        }

        @Override
        public List<ScoredContent> publishedByAuthorsSince(Collection<Long> authorIds, Instant since,
                                                           ContentRating viewerRating, int limit, ContentScope scope) {
            awaitBarrier(barrier, threads);
            return List.of(new ScoredContent(70L, 3.0));
        }

        @Override
        public List<TitleMatch> similarTitles(Collection<Long> seedArticleIds, ContentRating viewerRating,
                                              Collection<Long> excludedIds, int perSeedLimit, ContentScope scope) {
            awaitBarrier(barrier, threads);
            return List.of(new TitleMatch(10L, 80L, 0.75));
        }
    }

    private static final class EmptyEngagementQuery implements ArticleEngagementQuery {
        @Override
        public List<Engagement> recentEngagements(long userId, int limit) {
            return List.of();
        }

        @Override
        public List<CoEngagement> coEngagements(Collection<Long> seedArticleIds, long viewerId, int perSeedLimit) {
            return List.of();
        }
    }
}
