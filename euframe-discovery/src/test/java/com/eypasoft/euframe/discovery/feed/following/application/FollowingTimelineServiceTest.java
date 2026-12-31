package com.eypasoft.euframe.discovery.feed.following.application;

import com.eypasoft.euframe.common.concurrent.BoundedReadExecutors;
import com.eypasoft.euframe.common.concurrent.ParallelReads;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.TimelineBound;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.api.ListContentByAuthorsUseCase;
import com.eypasoft.euframe.content.api.query.ContentFeedView;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.FollowingTimelineFilter;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.FollowingViewer;
import com.eypasoft.euframe.discovery.feed.following.application.query.FollowingTimelineView;
import com.eypasoft.euframe.discovery.feed.following.domain.TimelineSource;
import com.eypasoft.euframe.engagement.api.ArticleLikeQuery;
import com.eypasoft.euframe.forum.api.ListTopicsByAuthorsUseCase;
import com.eypasoft.euframe.forum.api.TopicFavoriteQuery;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.forum.application.query.ForumTopicCardView;
import com.eypasoft.euframe.user.api.FollowDirectory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 两路归并的正确性：用按 keyset 语义实现的内存来源代替数据库，逐页翻到底，
 * 拼起来必须恰好是全部记录按 (时间, 来源, id) 排好的样子——不重、不漏，同一时刻的也一样。
 */
class FollowingTimelineServiceTest {
    private static final long VIEWER = 1L;
    private static final long ALICE = 10L;
    private static final long BOB = 11L;
    private static final long STRANGER = 99L;
    private static final Instant T0 = Instant.parse("2026-09-20T08:00:00.000001Z");
    private static final FollowingViewer VIEWER_AS_VIP = new FollowingViewer(
            VIEWER, ContentRating.TEEN, new ForumSearchViewer(VIEWER, true, false));

    private final FakeContent content = new FakeContent();
    private final FakeTopics topics = new FakeTopics();

    @Test
    void someoneWhoFollowsNobodyGetsAnEmptyPageWithoutTouchingTheSources() {
        var service = service((follower, limit) -> List.of());

        FollowingTimelineView.Page page = service.timeline(VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL);

        assertThat(page.items()).isEmpty();
        assertThat(page.followingAnyone()).isFalse();
        assertThat(page.hasMore()).isFalse();
        assertThat(content.calls + topics.calls).isZero();
    }

    @Test
    void pagingThroughTheMergedTimelineVisitsEveryEntryExactlyOnceInOrder() {
        // 同一时刻：两条作品 + 两条帖子；另有交错的单条，以及不相关作者的记录
        content.add(1, ALICE, T0.plusSeconds(30));
        content.add(2, BOB, T0.plusSeconds(20));
        content.add(3, ALICE, T0.plusSeconds(20));
        content.add(4, BOB, T0.plusSeconds(5));
        content.add(5, STRANGER, T0.plusSeconds(25));
        topics.add(7, BOB, T0.plusSeconds(20));
        topics.add(8, ALICE, T0.plusSeconds(20));
        topics.add(9, ALICE, T0.plusSeconds(10));
        topics.add(6, BOB, T0);
        var service = service((follower, limit) -> List.of(ALICE, BOB));

        List<String> visited = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            FollowingTimelineView.Page page = service.timeline(VIEWER_AS_VIP, cursor, 3, FollowingTimelineFilter.ALL);
            assertThat(page.followingAnyone()).isTrue();
            assertThat(page.items()).hasSizeLessThanOrEqualTo(3);
            page.items().forEach(entry -> visited.add(label(entry)));
            assertThat(page.nextCursor() == null).isEqualTo(!page.hasMore());
            cursor = page.nextCursor();
            pages++;
        } while (cursor != null);

        assertThat(visited).containsExactly(
                "CONTENT:1",
                "CONTENT:3", "CONTENT:2", "FORUM_TOPIC:8", "FORUM_TOPIC:7",
                "FORUM_TOPIC:9",
                "CONTENT:4",
                "FORUM_TOPIC:6");
        assertThat(pages).isEqualTo(3);
    }

    @Test
    void asksEachSourceForOneMoreThanAPageUsingTheViewersOwnPermissions() {
        content.add(1, ALICE, T0);
        var service = service((follower, limit) -> {
            assertThat(follower).isEqualTo(VIEWER);
            assertThat(limit).isEqualTo(FollowingTimelineService.MAX_FOLLOWED_AUTHORS);
            return List.of(ALICE);
        });

        service.timeline(VIEWER_AS_VIP, null, 5, FollowingTimelineFilter.ALL);

        assertThat(content.lastLimit).isEqualTo(6);
        assertThat(topics.lastLimit).isEqualTo(6);
        assertThat(content.lastRating).isEqualTo(ContentRating.TEEN);
        assertThat(topics.lastViewer).isEqualTo(VIEWER_AS_VIP.forumViewer());
    }

    @Test
    void aTimelineThatFitsExactlyInOnePageHasNoNextCursor() {
        content.add(1, ALICE, T0.plusSeconds(2));
        topics.add(2, ALICE, T0.plusSeconds(1));
        var service = service((follower, limit) -> List.of(ALICE));

        FollowingTimelineView.Page page = service.timeline(VIEWER_AS_VIP, null, 2, FollowingTimelineFilter.ALL);

        assertThat(page.items()).extracting(FollowingTimelineServiceTest::label)
                .containsExactly("CONTENT:1", "FORUM_TOPIC:2");
        assertThat(page.hasMore()).isFalse();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void followedAccountsThatPublishedNothingYieldAnEmptyPageThatStillSaysTheyFollowSomeone() {
        var service = service((follower, limit) -> List.of(ALICE));

        FollowingTimelineView.Page page = service.timeline(VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL);

        assertThat(page.items()).isEmpty();
        assertThat(page.followingAnyone()).isTrue();
    }

    @Test
    void theSourceFilterOnlyAsksTheChosenSource() {
        content.add(1, ALICE, T0.plusSeconds(2));
        topics.add(2, ALICE, T0.plusSeconds(1));
        var service = service((follower, limit) -> List.of(ALICE));

        FollowingTimelineView.Page worksOnly = service.timeline(VIEWER_AS_VIP, null, 20, new FollowingTimelineFilter(TimelineSource.CONTENT, null));
        assertThat(worksOnly.items()).extracting(FollowingTimelineServiceTest::label).containsExactly("CONTENT:1");
        assertThat(topics.calls).isZero();

        FollowingTimelineView.Page topicsOnly = service.timeline(VIEWER_AS_VIP, null, 20, new FollowingTimelineFilter(TimelineSource.FORUM_TOPIC, null));
        assertThat(topicsOnly.items()).extracting(FollowingTimelineServiceTest::label).containsExactly("FORUM_TOPIC:2");
        assertThat(content.calls).isEqualTo(1);
    }

    @Test
    void narrowsTheTimelineToOneFollowedAuthorAndCombinesWithTheSourceFilter() {
        content.add(1, ALICE, T0.plusSeconds(4));
        content.add(2, BOB, T0.plusSeconds(3));
        topics.add(7, ALICE, T0.plusSeconds(2));
        topics.add(8, BOB, T0.plusSeconds(1));
        var service = service((follower, limit) -> List.of(ALICE, BOB));

        FollowingTimelineView.Page bobOnly = service.timeline(VIEWER_AS_VIP, null, 20, new FollowingTimelineFilter(null, BOB));
        assertThat(bobOnly.items()).extracting(FollowingTimelineServiceTest::label)
                .containsExactly("CONTENT:2", "FORUM_TOPIC:8");
        assertThat(content.lastAuthors).containsExactly(BOB);

        FollowingTimelineView.Page alicesTopics = service.timeline(VIEWER_AS_VIP, null, 20,
                new FollowingTimelineFilter(TimelineSource.FORUM_TOPIC, ALICE));
        assertThat(alicesTopics.items()).extracting(FollowingTimelineServiceTest::label).containsExactly("FORUM_TOPIC:7");
    }

    @Test
    void someoneTheViewerDoesNotFollowIsNotPartOfTheFollowingTimeline() {
        content.add(5, STRANGER, T0);
        var service = service((follower, limit) -> List.of(ALICE));

        FollowingTimelineView.Page page = service.timeline(VIEWER_AS_VIP, null, 20, new FollowingTimelineFilter(null, STRANGER));

        assertThat(page.items()).isEmpty();
        // 仍然关注着别人：空态要说「这位没有动态」，而不是「你还没关注任何人」
        assertThat(page.followingAnyone()).isTrue();
        assertThat(content.calls + topics.calls).isZero();
    }

    @Test
    void aMissingFilterMeansEverything() {
        content.add(1, ALICE, T0.plusSeconds(1));
        topics.add(2, ALICE, T0);
        var service = service((follower, limit) -> List.of(ALICE));

        assertThat(service.timeline(VIEWER_AS_VIP, null, 20, null).items()).hasSize(2);
    }

    @Test
    void carriesTheViewersLikeAndFavoriteStateForExactlyTheEntriesOnThePage() {
        content.add(1, ALICE, T0.plusSeconds(4));
        content.add(2, ALICE, T0.plusSeconds(3));
        topics.add(7, ALICE, T0.plusSeconds(2));
        topics.add(8, ALICE, T0.plusSeconds(1));
        likedArticles.add(2L);
        favoritedTopics.add(7L);
        var service = service((follower, limit) -> List.of(ALICE));

        FollowingTimelineView.Page page = service.timeline(VIEWER_AS_VIP, null, 3, FollowingTimelineFilter.ALL);

        assertThat(page.items()).extracting(entry -> label(entry) + ":" + entry.liked() + ":" + entry.favorited())
                .containsExactly("CONTENT:1:false:false", "CONTENT:2:true:false", "FORUM_TOPIC:7:false:true");
        // 只为留在这一页里的条目查状态：第 4 条（帖子 8）被挤出本页，不该出现在查询里
        assertThat(likeQueries).containsExactly(List.of(1L, 2L));
        assertThat(favoriteQueries).containsExactly(List.of(7L));
    }

    @Test
    void skipsTheStateLookupForASourceWithNothingOnThePage() {
        content.add(1, ALICE, T0);
        var service = service((follower, limit) -> List.of(ALICE));

        service.timeline(VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL);

        assertThat(likeQueries).hasSize(1);
        assertThat(favoriteQueries).isEmpty();
    }

    @Test
    void timelineRunsFanOutAndViewerStateReadsConcurrentlyAndMatchesSequentialOutput() {
        ExecutorService executor = new FollowingTimelineReadExecutorConfig().followingTimelineReadExecutor(6, 16);
        try {
            content.add(1, ALICE, T0.plusSeconds(4));
            content.add(2, BOB, T0.plusSeconds(2));
            topics.add(7, ALICE, T0.plusSeconds(3));
            topics.add(8, BOB, T0.plusSeconds(1));
            likedArticles.add(2L);
            favoritedTopics.add(7L);

            CountDownLatch fanOutBarrier = new CountDownLatch(2);
            CountDownLatch stateBarrier = new CountDownLatch(2);
            Set<String> fanOutThreads = ConcurrentHashMap.newKeySet();
            Set<String> stateThreads = ConcurrentHashMap.newKeySet();

            FollowDirectory follows = (follower, limit) -> List.of(ALICE, BOB);
            ListContentByAuthorsUseCase parallelContents = (authors, before, limit, rating) -> {
                awaitBarrier(fanOutBarrier, fanOutThreads);
                return content.listPublishedBy(authors, before, limit, rating);
            };
            ListTopicsByAuthorsUseCase parallelTopics = (authors, before, limit, viewer) -> {
                awaitBarrier(fanOutBarrier, fanOutThreads);
                return topics.listPublishedBy(authors, before, limit, viewer);
            };
            ArticleLikeQuery parallelLikes = (userId, articleIds) -> {
                awaitBarrier(stateBarrier, stateThreads);
                return articleIds.stream().filter(likedArticles::contains).collect(java.util.stream.Collectors.toSet());
            };
            TopicFavoriteQuery parallelFavorites = (userId, topicIds) -> {
                awaitBarrier(stateBarrier, stateThreads);
                return topicIds.stream().filter(favoritedTopics::contains).collect(java.util.stream.Collectors.toSet());
            };

            FollowingTimelineService parallel = new FollowingTimelineService(
                    follows, parallelContents, parallelTopics, parallelLikes, parallelFavorites,
                    RuntimeSettingsProvider.DEFAULTS, executor);
            FollowingTimelineView.Page parallelPage = parallel.timeline(VIEWER_AS_VIP, null, 3, FollowingTimelineFilter.ALL);

            assertThat(fanOutThreads).hasSize(2).allSatisfy(name -> assertThat(name).startsWith("following-timeline-read-"));
            assertThat(stateThreads).hasSize(2).allSatisfy(name -> assertThat(name).startsWith("following-timeline-read-"));

            FollowingTimelineView.Page sequentialPage = service(follows)
                    .timeline(VIEWER_AS_VIP, null, 3, FollowingTimelineFilter.ALL);
            assertThat(parallelPage).isEqualTo(sequentialPage);
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void singleEnabledSourceAndSingleViewerStateRunDirectlyOnCallingThread() {
        content.add(1, ALICE, T0.plusSeconds(2));
        topics.add(2, ALICE, T0.plusSeconds(1));
        String callerThread = Thread.currentThread().getName();
        Executor failingExecutor = command -> {
            throw new AssertionError("Executor should not be used when only one branch is enabled");
        };

        // Case 1: filter restricts to CONTENT -> only content + likes run on caller thread
        Set<String> case1Threads = ConcurrentHashMap.newKeySet();
        var contentOnlyService = new FollowingTimelineService(
                (follower, limit) -> List.of(ALICE),
                (authors, before, limit, rating) -> {
                    case1Threads.add(Thread.currentThread().getName());
                    return content.listPublishedBy(authors, before, limit, rating);
                },
                (authors, before, limit, viewer) -> {
                    throw new AssertionError("Topics source should not be called");
                },
                (userId, articleIds) -> {
                    case1Threads.add(Thread.currentThread().getName());
                    return Set.of(1L);
                },
                (userId, topicIds) -> {
                    throw new AssertionError("Favorites lookup should not be called");
                },
                RuntimeSettingsProvider.DEFAULTS,
                failingExecutor);

        FollowingTimelineView.Page contentOnly = contentOnlyService.timeline(
                VIEWER_AS_VIP, null, 20, new FollowingTimelineFilter(TimelineSource.CONTENT, null));
        assertThat(contentOnly.items()).extracting(FollowingTimelineServiceTest::label).containsExactly("CONTENT:1");
        assertThat(contentOnly.items().getFirst().liked()).isTrue();
        assertThat(case1Threads).containsExactly(callerThread);

        // Case 2: RuntimeSettingsProvider disables all content modules -> only topics + favorites run on caller thread
        var settings = mock(RuntimeSettingsProvider.class);
        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                false, false, false, false, false, true, true, true));
        Set<String> case2Threads = ConcurrentHashMap.newKeySet();
        var topicsOnlyService = new FollowingTimelineService(
                (follower, limit) -> List.of(ALICE),
                (authors, before, limit, rating) -> {
                    throw new AssertionError("Content source should not be called when content modules are disabled");
                },
                (authors, before, limit, viewer) -> {
                    case2Threads.add(Thread.currentThread().getName());
                    return topics.listPublishedBy(authors, before, limit, viewer);
                },
                (userId, articleIds) -> {
                    throw new AssertionError("Likes lookup should not be called");
                },
                (userId, topicIds) -> {
                    case2Threads.add(Thread.currentThread().getName());
                    return Set.of(2L);
                },
                settings,
                failingExecutor);

        FollowingTimelineView.Page topicsOnly = topicsOnlyService.timeline(
                VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL);
        assertThat(topicsOnly.items()).extracting(FollowingTimelineServiceTest::label).containsExactly("FORUM_TOPIC:2");
        assertThat(topicsOnly.items().getFirst().favorited()).isTrue();
        assertThat(case2Threads).containsExactly(callerThread);
    }

    @Test
    void timelineFailsFastCancelsSiblingsAndUnwrapsExceptions() {
        ExecutorService executor = new FollowingTimelineReadExecutorConfig().followingTimelineReadExecutor(6, 16);
        CountDownLatch releaseSlowSiblings = new CountDownLatch(1);
        try {
            // Case 1: fan-out branch fails -> fail fast and unwrap BusinessException
            var fanOutFailService = new FollowingTimelineService(
                    (follower, limit) -> List.of(ALICE),
                    (authors, before, limit, rating) -> {
                        awaitQuietly(releaseSlowSiblings);
                        return List.of();
                    },
                    (authors, before, limit, viewer) -> {
                        throw new BusinessException(503, "forum.unavailable", "论坛查询失败");
                    },
                    (userId, articleIds) -> Set.of(),
                    (userId, topicIds) -> Set.of(),
                    RuntimeSettingsProvider.DEFAULTS,
                    executor);

            long fanOutStart = System.nanoTime();
            assertThatThrownBy(() -> fanOutFailService.timeline(VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(503);
                        assertThat(ex.getMessage()).isEqualTo("论坛查询失败");
                    });
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - fanOutStart)).isLessThan(2000L);

            // Case 2: viewer-state branch fails -> fail fast and unwrap BusinessException
            content.add(1, ALICE, T0.plusSeconds(2));
            topics.add(2, ALICE, T0.plusSeconds(1));
            var stateFailService = new FollowingTimelineService(
                    (follower, limit) -> List.of(ALICE),
                    content,
                    topics,
                    (userId, articleIds) -> {
                        awaitQuietly(releaseSlowSiblings);
                        return Set.of();
                    },
                    (userId, topicIds) -> {
                        throw new BusinessException(503, "favorites.unavailable", "收藏状态查询失败");
                    },
                    RuntimeSettingsProvider.DEFAULTS,
                    executor);

            long stateStart = System.nanoTime();
            assertThatThrownBy(() -> stateFailService.timeline(VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(503);
                        assertThat(ex.getMessage()).isEqualTo("收藏状态查询失败");
                    });
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stateStart)).isLessThan(2000L);

            // Case 3: ParallelReads.awaitAll cancels sibling future directly
            CompletableFuture<String> failing = CompletableFuture.supplyAsync(() -> {
                throw new BusinessException(503, "feed.unavailable", "查询不可用");
            }, executor);
            CompletableFuture<String> sibling = new CompletableFuture<>();
            assertThatThrownBy(() -> ParallelReads.awaitAll(failing, sibling))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("查询不可用");
            assertThat(sibling.isCancelled()).isTrue();

            // Case 4: executor rejects second task -> first submitted future is cancelled before running
            List<Runnable> queued = new ArrayList<>();
            AtomicBoolean firstInvoked = new AtomicBoolean(false);
            AtomicInteger submissions = new AtomicInteger();
            Executor rejectingSecond = command -> {
                if (submissions.incrementAndGet() == 1) {
                    queued.add(command);
                } else {
                    throw new RejectedExecutionException("pool rejected second task");
                }
            };
            var rejectService = new FollowingTimelineService(
                    (follower, limit) -> List.of(ALICE),
                    (authors, before, limit, rating) -> {
                        firstInvoked.set(true);
                        return List.of();
                    },
                    topics,
                    (userId, articleIds) -> Set.of(),
                    (userId, topicIds) -> Set.of(),
                    RuntimeSettingsProvider.DEFAULTS,
                    rejectingSecond);

            assertThatThrownBy(() -> rejectService.timeline(VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL))
                    .isInstanceOf(RejectedExecutionException.class);
            assertThat(queued).hasSize(1);
            queued.forEach(Runnable::run);
            assertThat(firstInvoked).isFalse();
        } finally {
            releaseSlowSiblings.countDown();
            executor.shutdown();
        }
    }

    @Test
    void timelineFallsBackToCallerThreadUnderPoolSaturationWithoutRejection() {
        ExecutorService saturatedPool = new FollowingTimelineReadExecutorConfig().followingTimelineReadExecutor(1, 0);
        CountDownLatch releaseFanOutWorker = new CountDownLatch(1);
        CountDownLatch releaseStateWorker = new CountDownLatch(1);
        Set<String> fanOutThreads = ConcurrentHashMap.newKeySet();
        Set<String> stateThreads = ConcurrentHashMap.newKeySet();
        String callerThread = Thread.currentThread().getName();
        try {
            content.add(1, ALICE, T0.plusSeconds(2));
            topics.add(2, ALICE, T0.plusSeconds(1));

            var service = new FollowingTimelineService(
                    (follower, limit) -> List.of(ALICE),
                    (authors, before, limit, rating) -> {
                        fanOutThreads.add(Thread.currentThread().getName());
                        awaitQuietly(releaseFanOutWorker);
                        return content.listPublishedBy(authors, before, limit, rating);
                    },
                    (authors, before, limit, viewer) -> {
                        fanOutThreads.add(Thread.currentThread().getName());
                        releaseFanOutWorker.countDown();
                        return topics.listPublishedBy(authors, before, limit, viewer);
                    },
                    (userId, articleIds) -> {
                        stateThreads.add(Thread.currentThread().getName());
                        awaitQuietly(releaseStateWorker);
                        return Set.of(1L);
                    },
                    (userId, topicIds) -> {
                        stateThreads.add(Thread.currentThread().getName());
                        releaseStateWorker.countDown();
                        return Set.of(2L);
                    },
                    RuntimeSettingsProvider.DEFAULTS,
                    saturatedPool);

            FollowingTimelineView.Page page = service.timeline(VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL);

            assertThat(page.items()).extracting(FollowingTimelineServiceTest::label)
                    .containsExactly("CONTENT:1", "FORUM_TOPIC:2");
            assertThat(fanOutThreads).contains(callerThread);
            assertThat(fanOutThreads).anyMatch(name -> name.startsWith("following-timeline-read-"));
            assertThat(stateThreads).contains(callerThread);
            assertThat(stateThreads).anyMatch(name -> name.startsWith("following-timeline-read-"));
        } finally {
            releaseFanOutWorker.countDown();
            releaseStateWorker.countDown();
            saturatedPool.shutdown();
        }
    }

    @Test
    void parallelExecutionReducesSimulatedLatencyComparedToSequential() {
        ExecutorService executor = new FollowingTimelineReadExecutorConfig().followingTimelineReadExecutor(6, 16);
        try {
            long simulatedDelayMs = 80L;
            content.add(1, ALICE, T0.plusSeconds(2));
            topics.add(2, ALICE, T0.plusSeconds(1));

            FollowDirectory follows = (follower, limit) -> List.of(ALICE);
            ListContentByAuthorsUseCase slowContents = (authors, before, limit, rating) -> {
                sleepQuietly(simulatedDelayMs);
                return content.listPublishedBy(authors, before, limit, rating);
            };
            ListTopicsByAuthorsUseCase slowTopics = (authors, before, limit, viewer) -> {
                sleepQuietly(simulatedDelayMs);
                return topics.listPublishedBy(authors, before, limit, viewer);
            };
            ArticleLikeQuery slowLikes = (userId, articleIds) -> {
                sleepQuietly(simulatedDelayMs);
                return Set.of(1L);
            };
            TopicFavoriteQuery slowFavorites = (userId, topicIds) -> {
                sleepQuietly(simulatedDelayMs);
                return Set.of(2L);
            };

            var sequential = new FollowingTimelineService(follows, slowContents, slowTopics, slowLikes, slowFavorites);
            var parallel = new FollowingTimelineService(
                    follows, slowContents, slowTopics, slowLikes, slowFavorites,
                    RuntimeSettingsProvider.DEFAULTS, executor);

            long seqStart = System.nanoTime();
            sequential.timeline(VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL);
            long seqMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - seqStart);

            long parStart = System.nanoTime();
            parallel.timeline(VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL);
            long parMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - parStart);

            assertThat(seqMillis).isGreaterThanOrEqualTo(simulatedDelayMs * 4 - 20);
            assertThat(parMillis).isLessThan(seqMillis - simulatedDelayMs);
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void springConfigBindsFollowingTimelineReadExecutorPropertiesAndWiresIntoService() {
        content.add(1, ALICE, T0.plusSeconds(2));
        topics.add(2, ALICE, T0.plusSeconds(1));
        Set<String> threads = ConcurrentHashMap.newKeySet();

        BoundedReadExecutors.BoundedReadExecutor[] captured = new BoundedReadExecutors.BoundedReadExecutor[1];
        new ApplicationContextRunner()
                .withUserConfiguration(FollowingTimelineReadExecutorConfig.class, FollowingTimelineService.class)
                .withBean("otherExecutor", Executor.class, () -> Runnable::run)
                .withBean(FollowDirectory.class, () -> (follower, limit) -> List.of(ALICE))
                .withBean(ListContentByAuthorsUseCase.class, () -> (authors, before, limit, rating) -> {
                    threads.add(Thread.currentThread().getName());
                    return content.listPublishedBy(authors, before, limit, rating);
                })
                .withBean(ListTopicsByAuthorsUseCase.class, () -> (authors, before, limit, viewer) -> {
                    threads.add(Thread.currentThread().getName());
                    return topics.listPublishedBy(authors, before, limit, viewer);
                })
                .withBean(ArticleLikeQuery.class, () -> (userId, articleIds) -> {
                    threads.add(Thread.currentThread().getName());
                    return Set.of(1L);
                })
                .withBean(TopicFavoriteQuery.class, () -> (userId, topicIds) -> {
                    threads.add(Thread.currentThread().getName());
                    return Set.of(2L);
                })
                .withBean(RuntimeSettingsProvider.class, () -> RuntimeSettingsProvider.DEFAULTS)
                .withPropertyValues(
                        "app.feed.following.read-pool.size=4",
                        "app.feed.following.read-pool.queue-capacity=8")
                .run(context -> {
                    assertThat(context).hasBean(FollowingTimelineReadExecutorConfig.BEAN_NAME);
                    ExecutorService bean = context.getBean(FollowingTimelineReadExecutorConfig.BEAN_NAME, ExecutorService.class);
                    assertThat(bean).isInstanceOf(BoundedReadExecutors.BoundedReadExecutor.class);
                    BoundedReadExecutors.BoundedReadExecutor pool = (BoundedReadExecutors.BoundedReadExecutor) bean;
                    captured[0] = pool;
                    assertThat(pool.getCorePoolSize()).isEqualTo(4);
                    assertThat(pool.getMaximumPoolSize()).isEqualTo(4);
                    assertThat(pool.getQueueCapacity()).isEqualTo(8);
                    assertThat(pool.getThreadNamePrefix()).isEqualTo("following-timeline-read-");
                    assertThat(pool.getRejectedExecutionHandler())
                            .isInstanceOf(ThreadPoolExecutor.CallerRunsPolicy.class);

                    FollowingTimelineService wired = context.getBean(FollowingTimelineService.class);
                    FollowingTimelineView.Page page = wired.timeline(VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL);
                    assertThat(page.items()).hasSize(2);
                    assertThat(threads).isNotEmpty().allSatisfy(name -> assertThat(name).startsWith("following-timeline-read-"));
                });
        assertThat(captured[0]).isNotNull();
        assertThat(captured[0].isShutdown()).isTrue();
    }

    private final java.util.Set<Long> likedArticles = new java.util.HashSet<>();
    private final java.util.Set<Long> favoritedTopics = new java.util.HashSet<>();
    private final List<List<Long>> likeQueries = new ArrayList<>();
    private final List<List<Long>> favoriteQueries = new ArrayList<>();

    private FollowingTimelineService service(com.eypasoft.euframe.user.api.FollowDirectory follows) {
        return new FollowingTimelineService(follows, content, topics,
                (userId, articleIds) -> {
                    assertThat(userId).isEqualTo(VIEWER);
                    likeQueries.add(List.copyOf(articleIds));
                    return articleIds.stream().filter(likedArticles::contains).collect(java.util.stream.Collectors.toSet());
                },
                (userId, topicIds) -> {
                    assertThat(userId).isEqualTo(VIEWER);
                    favoriteQueries.add(List.copyOf(topicIds));
                    return topicIds.stream().filter(favoritedTopics::contains).collect(java.util.stream.Collectors.toSet());
                });
    }

    private static String label(FollowingTimelineView.Entry entry) {
        return entry.kind() + ":" + (entry.kind() == TimelineSource.CONTENT ? entry.content().id() : entry.topic().id());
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

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted during simulated delay", ex);
        }
    }

    private record Row(long id, long authorId, Instant publishedAt) { }

    /** 与 SQL 同一语义：作者过滤 → (published_at, id) < 上界 → 按 (published_at, id) 倒序 → LIMIT。 */
    private static List<Row> select(List<Row> rows, Collection<Long> authorIds, TimelineBound before, int limit) {
        return rows.stream()
                .filter(row -> authorIds.contains(row.authorId()))
                .filter(row -> before == null || row.publishedAt().isBefore(before.at())
                        || (row.publishedAt().equals(before.at()) && row.id() < before.idBelow()))
                .sorted(Comparator.comparing(Row::publishedAt).thenComparingLong(Row::id).reversed())
                .limit(limit)
                .toList();
    }

    private static final class FakeContent implements ListContentByAuthorsUseCase {
        private final List<Row> rows = new ArrayList<>();
        private int calls;
        private int lastLimit;
        private ContentRating lastRating;
        private List<Long> lastAuthors = List.of();

        void add(long id, long authorId, Instant publishedAt) {
            rows.add(new Row(id, authorId, publishedAt));
        }

        @Override
        public List<ContentFeedView.Item> listPublishedBy(Collection<Long> authorIds, TimelineBound before, int limit,
                                                          ContentRating viewerRating) {
            calls++;
            lastLimit = limit;
            lastRating = viewerRating;
            lastAuthors = List.copyOf(authorIds);
            return select(rows, authorIds, before, limit).stream()
                    .map(row -> new ContentFeedView.Item(Long.toString(row.id()), Long.toString(row.authorId()),
                            ArticleType.VIDEO, "作品" + row.id(), "", null, null,
                            new ContentFeedView.StatisticsView(0, 0, 0, 0), row.publishedAt(), List.of(),
                            new ContentFeedView.VideoPreview("VIDEO", null)))
                    .toList();
        }
    }

    private static final class FakeTopics implements ListTopicsByAuthorsUseCase {
        private final List<Row> rows = new ArrayList<>();
        private int calls;
        private int lastLimit;
        private ForumSearchViewer lastViewer;

        void add(long id, long authorId, Instant publishedAt) {
            rows.add(new Row(id, authorId, publishedAt));
        }

        @Override
        public List<ForumTopicCardView> listPublishedBy(Collection<Long> authorIds, TimelineBound before, int limit,
                                                        ForumSearchViewer viewer) {
            calls++;
            lastLimit = limit;
            lastViewer = viewer;
            return select(rows, authorIds, before, limit).stream()
                    .map(row -> new ForumTopicCardView(Long.toString(row.id()), "water", "灌水", "DISCUSSION", false,
                            "帖子" + row.id(), "", List.of(), false, "", "PUBLIC",
                            new ForumTopicCardView.Author(Long.toString(row.authorId()), "作者", ""),
                            List.of(), 0, 0, 0, row.publishedAt()))
                    .toList();
        }
    }
}
