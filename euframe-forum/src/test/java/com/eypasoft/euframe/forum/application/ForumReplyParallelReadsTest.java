package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.concurrent.BoundedReadExecutors;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase.ChildPage;
import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase.ReplyPage;
import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase.ReplySort;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort.ReplyRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import com.eypasoft.euframe.user.api.UserBlockDirectory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证 ForumReplyService 的独立只读查询在有界线程池上并发执行且输出与串行一致，
 * 并验证异常透传、配置绑定与无外层只读事务约束。
 */
class ForumReplyParallelReadsTest {
    private static final long TOPIC_ID = 42L;
    private static final long TOPIC_AUTHOR = 7L;
    private static final long REPLIER = 21L;
    private static final long VIEWER = 50L;

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        executor = new ForumReplyReadExecutorConfig().forumReplyReadExecutor(6, 16);
    }

    @AfterEach
    void tearDown() {
        executor.shutdown();
    }

    @Test
    void listRepliesRunsPhase1AndPhase3ConcurrentlyAndMatchesSequentialOutput() {
        CountDownLatch phase1Barrier = new CountDownLatch(2);
        CountDownLatch phase3Barrier = new CountDownLatch(3);
        Set<String> phase1Threads = ConcurrentHashMap.newKeySet();
        Set<String> phase3Threads = ConcurrentHashMap.newKeySet();

        ReplyRecord floor1 = floor(10L, REPLIER, 1);
        ReplyRecord floor2 = floor(11L, TOPIC_AUTHOR, 2);
        ReplyRecord highlightOutOfPage = floor(50L, TOPIC_AUTHOR, 50);
        List<ReplyRecord> children = List.of(
                childReply(101L, TOPIC_AUTHOR, 10L, REPLIER),
                childReply(102L, REPLIER, 10L, TOPIC_AUTHOR),
                childReply(103L, VIEWER, 10L, REPLIER));
        Map<Long, AuthorSummary> authorSummaries = Map.of(
                TOPIC_AUTHOR, new AuthorSummary(TOPIC_AUTHOR, "楼主", ""),
                REPLIER, new AuthorSummary(REPLIER, "层主", ""),
                VIEWER, new AuthorSummary(VIEWER, "路人", ""));

        ForumReplyService parallelService = createService(executor, (topics, replies, authors) -> {
            stubTopic(topics);
            when(replies.listFloors(eq(TOPIC_ID), isNull(), eq(21), eq(ReplySort.OLDEST), isNull()))
                    .thenAnswer(inv -> {
                        awaitBarrier(phase1Barrier, phase1Threads);
                        return List.of(floor1, floor2);
                    });
            when(replies.listHighlighted(TOPIC_ID, 3))
                    .thenAnswer(inv -> {
                        awaitBarrier(phase1Barrier, phase1Threads);
                        return List.of(highlightOutOfPage);
                    });
            when(replies.listChildren(List.of(10L, 11L), 3)).thenReturn(children);
            when(authors.findByIds(any())).thenAnswer(inv -> {
                awaitBarrier(phase3Barrier, phase3Threads);
                return authorSummaries;
            });
            when(replies.findReactedReplyIds(eq(VIEWER), any())).thenAnswer(inv -> {
                awaitBarrier(phase3Barrier, phase3Threads);
                return Set.of(10L, 50L, 101L);
            });
            when(replies.countChildren(List.of(10L, 50L))).thenAnswer(inv -> {
                awaitBarrier(phase3Barrier, phase3Threads);
                return Map.of(10L, 5L, 50L, 4L);
            });
        });

        ForumReplyService sequentialService = createService(Runnable::run, (topics, replies, authors) -> {
            stubTopic(topics);
            when(replies.listFloors(eq(TOPIC_ID), isNull(), eq(21), eq(ReplySort.OLDEST), isNull()))
                    .thenReturn(List.of(floor1, floor2));
            when(replies.listHighlighted(TOPIC_ID, 3)).thenReturn(List.of(highlightOutOfPage));
            when(replies.listChildren(List.of(10L, 11L), 3)).thenReturn(children);
            when(authors.findByIds(any())).thenReturn(authorSummaries);
            when(replies.findReactedReplyIds(eq(VIEWER), any())).thenReturn(Set.of(10L, 50L, 101L));
            when(replies.countChildren(List.of(10L, 50L))).thenReturn(Map.of(10L, 5L, 50L, 4L));
        });

        ReplyPage parallelPage = parallelService.listReplies(TOPIC_ID, null, 20, ReplySort.OLDEST, false, VIEWER);
        ReplyPage sequentialPage = sequentialService.listReplies(TOPIC_ID, null, 20, ReplySort.OLDEST, false, VIEWER);

        assertThat(parallelPage).isEqualTo(sequentialPage);
        assertThat(phase1Threads).hasSize(2).allSatisfy(name -> assertThat(name).startsWith("forum-reply-read-"));
        assertThat(phase3Threads).hasSize(3).allSatisfy(name -> assertThat(name).startsWith("forum-reply-read-"));
    }

    @Test
    void listRepliesWithCursorSkipsHighlightsAndRunsPhase3Concurrently() {
        CountDownLatch phase3Barrier = new CountDownLatch(3);
        Set<String> phase3Threads = ConcurrentHashMap.newKeySet();
        ForumReplyPersistencePort[] repliesHolder = new ForumReplyPersistencePort[1];

        ReplyRecord floor1 = floor(20L, REPLIER, 21);
        List<ReplyRecord> children = List.of(
                childReply(201L, TOPIC_AUTHOR, 20L, null),
                childReply(202L, REPLIER, 20L, null),
                childReply(203L, VIEWER, 20L, null));

        ForumReplyService parallelService = createService(executor, (topics, replies, authors) -> {
            repliesHolder[0] = replies;
            stubTopic(topics);
            when(replies.listFloors(eq(TOPIC_ID), eq(19L), eq(21), eq(ReplySort.OLDEST), isNull()))
                    .thenReturn(List.of(floor1));
            when(replies.listChildren(List.of(20L), 3)).thenReturn(children);
            when(authors.findByIds(any())).thenAnswer(inv -> {
                awaitBarrier(phase3Barrier, phase3Threads);
                return Map.of();
            });
            when(replies.findReactedReplyIds(eq(VIEWER), any())).thenAnswer(inv -> {
                awaitBarrier(phase3Barrier, phase3Threads);
                return Set.of(20L);
            });
            when(replies.countChildren(List.of(20L))).thenAnswer(inv -> {
                awaitBarrier(phase3Barrier, phase3Threads);
                return Map.of(20L, 6L);
            });
        });

        ReplyPage page = parallelService.listReplies(TOPIC_ID, 19L, 20, ReplySort.OLDEST, false, VIEWER);

        assertThat(page.highlighted()).isEmpty();
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().liked()).isTrue();
        assertThat(page.items().getFirst().childCount()).isEqualTo(6L);
        verify(repliesHolder[0], never()).listHighlighted(anyLong(), anyInt());
        verify(repliesHolder[0], never()).listHighlighted(anyLong(), anyInt(), any());
        assertThat(phase3Threads).hasSize(3).allSatisfy(name -> assertThat(name).startsWith("forum-reply-read-"));
    }

    @Test
    void listChildrenRunsAuthorsAndLikedIdsConcurrentlyAndMatchesSequentialOutput() {
        CountDownLatch barrier = new CountDownLatch(2);
        Set<String> threads = ConcurrentHashMap.newKeySet();

        ReplyRecord parent = floor(10L, REPLIER, 1);
        ReplyRecord child1 = childReply(101L, TOPIC_AUTHOR, 10L, REPLIER);
        ReplyRecord child2 = childReply(102L, VIEWER, 10L, TOPIC_AUTHOR);
        Map<Long, AuthorSummary> authorSummaries = Map.of(
                TOPIC_AUTHOR, new AuthorSummary(TOPIC_AUTHOR, "楼主", ""),
                REPLIER, new AuthorSummary(REPLIER, "层主", ""),
                VIEWER, new AuthorSummary(VIEWER, "路人", ""));

        ForumReplyService parallelService = createService(executor, (topics, replies, authors) -> {
            stubTopic(topics);
            when(replies.findPublishedById(10L)).thenReturn(Optional.of(parent));
            when(replies.listChildrenPage(10L, null, 21)).thenReturn(List.of(child1, child2));
            when(authors.findByIds(any())).thenAnswer(inv -> {
                awaitBarrier(barrier, threads);
                return authorSummaries;
            });
            when(replies.findReactedReplyIds(eq(VIEWER), any())).thenAnswer(inv -> {
                awaitBarrier(barrier, threads);
                return Set.of(102L);
            });
        });

        ForumReplyService sequentialService = createService(Runnable::run, (topics, replies, authors) -> {
            stubTopic(topics);
            when(replies.findPublishedById(10L)).thenReturn(Optional.of(parent));
            when(replies.listChildrenPage(10L, null, 21)).thenReturn(List.of(child1, child2));
            when(authors.findByIds(any())).thenReturn(authorSummaries);
            when(replies.findReactedReplyIds(eq(VIEWER), any())).thenReturn(Set.of(102L));
        });

        ChildPage parallelPage = parallelService.listChildren(TOPIC_ID, 10L, null, 20, VIEWER);
        ChildPage sequentialPage = sequentialService.listChildren(TOPIC_ID, 10L, null, 20, VIEWER);

        assertThat(parallelPage).isEqualTo(sequentialPage);
        assertThat(threads).hasSize(2).allSatisfy(name -> assertThat(name).startsWith("forum-reply-read-"));
    }

    @Test
    void propagatesOriginalBusinessExceptionFromParallelStages() {
        ForumReplyService service = createService(executor, (topics, replies, authors) -> {
            stubTopic(topics);
            when(replies.listFloors(eq(TOPIC_ID), isNull(), eq(21), eq(ReplySort.OLDEST), isNull()))
                    .thenReturn(List.of(floor(10L, REPLIER, 1)));
            when(replies.listHighlighted(TOPIC_ID, 3))
                    .thenThrow(new BusinessException(503, "高亮回复暂不可用"));
        });

        assertThatThrownBy(() -> service.listReplies(TOPIC_ID, null, 20, ReplySort.OLDEST, false, VIEWER))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(503);
                    assertThat(ex.getMessage()).isEqualTo("高亮回复暂不可用");
                });
    }

    @Test
    void springConfigBindsForumReplyReadExecutorPropertiesAndShutsDownOnClose() {
        BoundedReadExecutors.BoundedReadExecutor[] captured = new BoundedReadExecutors.BoundedReadExecutor[1];
        new ApplicationContextRunner()
                .withUserConfiguration(ForumReplyReadExecutorConfig.class)
                .withPropertyValues(
                        "app.forum.reply.read-pool.size=4",
                        "app.forum.reply.read-pool.queue-capacity=8")
                .run(context -> {
                    assertThat(context).hasBean(ForumReplyReadExecutorConfig.BEAN_NAME);
                    ExecutorService bean = context.getBean(ForumReplyReadExecutorConfig.BEAN_NAME, ExecutorService.class);
                    assertThat(bean).isInstanceOf(BoundedReadExecutors.BoundedReadExecutor.class);
                    BoundedReadExecutors.BoundedReadExecutor pool = (BoundedReadExecutors.BoundedReadExecutor) bean;
                    captured[0] = pool;
                    assertThat(pool.getCorePoolSize()).isEqualTo(4);
                    assertThat(pool.getMaximumPoolSize()).isEqualTo(4);
                    assertThat(pool.getQueueCapacity()).isEqualTo(8);
                    assertThat(pool.getThreadNamePrefix()).isEqualTo("forum-reply-read-");
                    assertThat(pool.getRejectedExecutionHandler())
                            .isInstanceOf(ThreadPoolExecutor.CallerRunsPolicy.class);
                });
        assertThat(captured[0]).isNotNull();
        assertThat(captured[0].isShutdown()).isTrue();
    }

    @Test
    void readMethodsDoNotHoldOuterTransactionalAnnotation() throws NoSuchMethodException {
        assertThat(ForumReplyService.class.isAnnotationPresent(Transactional.class)).isFalse();
        Method listReplies = ForumReplyService.class.getMethod(
                "listReplies", long.class, Long.class, int.class, ReplySort.class, boolean.class, Long.class);
        Method listChildren = ForumReplyService.class.getMethod(
                "listChildren", long.class, long.class, Long.class, int.class, Long.class);
        assertThat(listReplies.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(listChildren.isAnnotationPresent(Transactional.class)).isFalse();
    }

    @FunctionalInterface
    private interface Stubber {
        void stub(ForumTopicPersistencePort topics, ForumReplyPersistencePort replies, ForumAuthorDirectoryPort authors);
    }

    private static ForumReplyService createService(Executor readExecutor, Stubber stubber) {
        ForumTopicPersistencePort topics = mock(ForumTopicPersistencePort.class);
        ForumReplyPersistencePort replies = mock(ForumReplyPersistencePort.class);
        ForumAuthorDirectoryPort authors = mock(ForumAuthorDirectoryPort.class);
        ForumGrowthPort growth = mock(ForumGrowthPort.class);
        ForumNotificationPort notifications = mock(ForumNotificationPort.class);
        UserSanctionQuery sanctions = mock(UserSanctionQuery.class);
        ForumDiscussionAccess access = mock(ForumDiscussionAccess.class);
        when(authors.findByIds(any())).thenReturn(Map.of());
        when(sanctions.findActiveMute(anyLong())).thenReturn(Optional.empty());
        when(access.requireReadable(any(), any())).thenReturn(new ForumDiscussionAccess.Reader(false));
        stubber.stub(topics, replies, authors);
        return new ForumReplyService(
                topics, replies, authors, new JsoupForumContentSanitizer(), growth, notifications,
                new ForumMentionNotifier(authors, notifications), sanctions, access,
                RuntimeSettingsProvider.DEFAULTS, UserBlockDirectory.NONE, readExecutor);
    }

    private static void stubTopic(ForumTopicPersistencePort topics) {
        TopicRecord topic = new TopicRecord(
                TOPIC_ID, 3L, "chat", "聊天灌水", TOPIC_AUTHOR, "DISCUSSION", 10L,
                "标题", "<p>正文</p>", "", "PUBLISHED", "PUBLIC", false, "NONE", false,
                0, 0, 0, 0, 0, "PUBLIC", Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, List.of(), true);
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic));
    }

    private static ReplyRecord floor(long id, long authorId, int floorNo) {
        return new ReplyRecord(id, TOPIC_ID, authorId, null, null, floorNo, "<p>内容</p>", 3, false, Instant.EPOCH, true);
    }

    private static ReplyRecord childReply(long id, long authorId, Long parentReplyId, Long replyToUserId) {
        return new ReplyRecord(id, TOPIC_ID, authorId, parentReplyId, replyToUserId, null,
                "<p>楼中楼</p>", 1, false, Instant.EPOCH, true);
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
}
