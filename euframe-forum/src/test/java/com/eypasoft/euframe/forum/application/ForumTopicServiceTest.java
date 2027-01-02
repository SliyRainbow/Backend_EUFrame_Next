package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.model.AuthorSummary;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.CreateTopic;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.TopicType;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.UpdateTopic;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.Viewer;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort.BoardRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.forum.application.port.out.ForumModeratorPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort.ForumNotification;
import com.eypasoft.euframe.forum.application.port.out.ForumPollPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort.ReplyRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumSubjectSummaryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicScorePersistencePort;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 论坛主题服务的状态机与权限边界。
 * sanitizer 用真实实现（纯函数），其余端口 mock —— 这样断言的是业务规则而不是 mock 的复读。
 */
class ForumTopicServiceTest {

    private ForumBoardPersistencePort boards;
    private ForumTopicPersistencePort topics;
    private ForumTagPersistencePort tags;
    private ForumReplyPersistencePort replies;
    private ForumPollPersistencePort polls;
    private ForumAuthorDirectoryPort authors;
    private ForumGrowthPort growth;
    private ForumNotificationPort notifications;
    private UserSanctionQuery sanctions;

    private static final long AUTHOR_ID = 7L;
    private static final long TOPIC_ID = 42L;

    @BeforeEach
    void setUp() {
        boards = mock(ForumBoardPersistencePort.class);
        topics = mock(ForumTopicPersistencePort.class);
        tags = mock(ForumTagPersistencePort.class);
        replies = mock(ForumReplyPersistencePort.class);
        polls = mock(ForumPollPersistencePort.class);
        authors = mock(ForumAuthorDirectoryPort.class);
        growth = mock(ForumGrowthPort.class);
        notifications = mock(ForumNotificationPort.class);
        sanctions = mock(UserSanctionQuery.class);

        when(authors.findByIds(any())).thenReturn(Map.of());
        when(tags.listByTopicIds(any())).thenReturn(Map.of());
        when(polls.findByTopicId(anyLong())).thenReturn(Optional.empty());
        stubBoard();
    }

    /** 固定的业务「今天」：浏览去重日期不应随运行机器的时区或当天日期漂移。 */
    private static final LocalDate BUSINESS_TODAY = LocalDate.of(2026, 3, 1);

    private static BusinessClock businessClock() {
        BusinessClock clock = mock(BusinessClock.class);
        when(clock.today()).thenReturn(BUSINESS_TODAY);
        return clock;
    }

    private ForumTopicService service(boolean reviewBeforePublish) {
        return service(reviewBeforePublish, mock(ForumModeratorPersistencePort.class));
    }

    private ForumTopicService service(boolean reviewBeforePublish, ForumModeratorPersistencePort moderators) {
        return service(reviewBeforePublish, moderators,
                com.eypasoft.euframe.common.service.RuntimeSettingsProvider.DEFAULTS, null);
    }

    private ForumTopicService service(
            boolean reviewBeforePublish,
            ForumModeratorPersistencePort moderators,
            com.eypasoft.euframe.common.service.RuntimeSettingsProvider runtimeSettings,
            com.eypasoft.euframe.user.api.IdentityAccountDirectory accounts
    ) {
        // 未被禁言：SpeechGuard 拿到 empty 即放行
        var authority = new ForumModeratorAuthority(moderators);
        var access = new ForumTopicAccess(authority, replies);
        var views = new ForumTopicViews(authors, tags, polls, new JsoupForumContentSanitizer(), access);
        return new ForumTopicService(boards, topics, tags, replies, polls, views, access,
                new JsoupForumContentSanitizer(), growth, notifications,
                new ForumMentionNotifier(authors, notifications), sanctions,
                authority, mock(ForumTopicScorePersistencePort.class),
                businessClock(), reviewBeforePublish, runtimeSettings, accounts);
    }

    private static ScheduledTaskRunner runImmediatelyTaskLock() {
        ScheduledTaskRunner lock = mock(ScheduledTaskRunner.class);
        org.mockito.Mockito.doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(2)).run();
            return true;
        }).when(lock).tryRun(any(), any(), any(Runnable.class));
        return lock;
    }

    // ---------- 发帖：草稿 / 先审后发 / 直接发布 ----------

    @Test
    void savesDraftWithoutAwardingPointsEvenWhenReviewIsOff() {
        stubBoard();
        stubInsertReturning("DRAFT");

        var detail = service(false).createTopic(new Viewer(AUTHOR_ID, false, false), createCommand(true));

        assertEquals("DRAFT", detail.status());
        verify(topics).insertTopic(argThatStatus("DRAFT"));
        verifyNoInteractions(growth);
    }

    @Test
    void routesToPendingWhenReviewIsOnAndAuthorCannotBypass() {
        stubBoard();
        stubInsertReturning("PENDING");

        var detail = service(true).createTopic(new Viewer(AUTHOR_ID, false, false), createCommand(false));

        assertEquals("PENDING", detail.status());
        verifyNoInteractions(growth);
    }

    @Test
    void publishesImmediatelyAndAwardsPointsWhenAuthorCanBypassReview() {
        stubBoard();
        stubInsertReturning("PUBLISHED");

        var detail = service(true).createTopic(new Viewer(AUTHOR_ID, false, true), createCommand(false));

        assertEquals("PUBLISHED", detail.status());
        verify(growth).fireTask(AUTHOR_ID, ForumGrowthPort.TASK_POST);
    }

    @Test
    void enforcesCommunityPolicySwitchesLevelThresholdDailyCapAndSensitiveWords() {
        stubBoard();
        var runtime = mock(com.eypasoft.euframe.common.service.RuntimeSettingsProvider.class);
        var accounts = mock(com.eypasoft.euframe.user.api.IdentityAccountDirectory.class);
        var moderators = mock(ForumModeratorPersistencePort.class);

        when(runtime.communityPolicy()).thenReturn(
                new com.eypasoft.euframe.common.service.RuntimeSettingsProvider.CommunityPolicy(false, false, true, 0, 0));
        var closedService = service(false, moderators, runtime, accounts);
        assertEquals(403, assertThrows(BusinessException.class,
                () -> closedService.createTopic(new Viewer(AUTHOR_ID, false, false), createCommand(false))).getStatus());

        stubInsertReturning("PUBLISHED");
        assertEquals("PUBLISHED", closedService.createTopic(new Viewer(AUTHOR_ID, false, true), createCommand(false)).status());

        when(runtime.communityPolicy()).thenReturn(
                new com.eypasoft.euframe.common.service.RuntimeSettingsProvider.CommunityPolicy(true, true, true, 2, 3));
        when(accounts.findById(AUTHOR_ID)).thenReturn(Optional.of(
                new com.eypasoft.euframe.user.api.IdentityAccountView(AUTHOR_ID, "u", "n", "", "", "USER", 1, 1L, 2)));
        assertEquals(403, assertThrows(BusinessException.class,
                () -> closedService.createTopic(new Viewer(AUTHOR_ID, false, false), createCommand(false))).getStatus());

        when(accounts.findById(AUTHOR_ID)).thenReturn(Optional.of(
                new com.eypasoft.euframe.user.api.IdentityAccountView(AUTHOR_ID, "u", "n", "", "", "USER", 1, 1L, 3)));
        when(topics.countSubmittedBetween(eq(AUTHOR_ID), any(), any())).thenReturn(2L);
        assertEquals(429, assertThrows(BusinessException.class,
                () -> closedService.createTopic(new Viewer(AUTHOR_ID, false, false), createCommand(false))).getStatus());

        when(topics.countSubmittedBetween(eq(AUTHOR_ID), any(), any())).thenReturn(1L);
        when(runtime.sensitiveWordMatcher()).thenReturn(
                com.eypasoft.euframe.common.utils.SensitiveWordMatcher.compile("涉赌广告"));
        CreateTopic dirty = new CreateTopic("chat", "正常标题", "<p>内含涉·赌·广·告</p>",
                TopicType.DISCUSSION, null, null, List.of(), null, null, false);
        assertEquals("content.sensitive_word_blocked", assertThrows(BusinessException.class,
                () -> closedService.createTopic(new Viewer(AUTHOR_ID, false, false), dirty)).getMessageKey());

        when(runtime.sensitiveWordMatcher()).thenReturn(com.eypasoft.euframe.common.utils.SensitiveWordMatcher.EMPTY);
        stubInsertReturning("PENDING");
        assertEquals("PENDING", closedService.createTopic(new Viewer(AUTHOR_ID, false, false), createCommand(false)).status());
    }

    @Test
    void rejectsTitlesOutsideTheAllowedLength() {
        stubBoard();
        ForumTopicService service = service(false);
        CreateTopic tooShort = new CreateTopic("chat", "a", "<p>body</p>",
                TopicType.DISCUSSION, null, null, List.of(), null, null, false);

        assertThrows(BusinessException.class, () -> service.createTopic(new Viewer(AUTHOR_ID, false, false), tooShort));
        verify(topics, never()).insertTopic(any());
    }

    @Test
    void rejectsContentThatIsEmptyOnceSanitized() {
        stubBoard();
        ForumTopicService service = service(false);
        CreateTopic scriptOnly = new CreateTopic("chat", "标题", "<script>alert(1)</script>",
                TopicType.DISCUSSION, null, null, List.of(), null, null, false);

        assertThrows(BusinessException.class, () -> service.createTopic(new Viewer(AUTHOR_ID, false, false), scriptOnly));
        verify(topics, never()).insertTopic(any());
    }

    // ---------- 发布草稿 ----------

    @Test
    void publishMovesDraftToPublishedAndAwardsPoints() {
        stubTopic(topic("DRAFT"));
        when(topics.changeStatus(TOPIC_ID, Set.of("DRAFT"), "PUBLISHED")).thenReturn(Optional.of("DRAFT"));

        service(false).publishTopic(new Viewer(AUTHOR_ID, false, false), TOPIC_ID);

        verify(topics).changeStatus(TOPIC_ID, Set.of("DRAFT"), "PUBLISHED");
        verify(growth).fireTask(AUTHOR_ID, ForumGrowthPort.TASK_POST);
    }

    @Test
    void publishSendsDraftToReviewQueueWhenReviewIsOn() {
        stubTopic(topic("DRAFT"));
        when(topics.changeStatus(TOPIC_ID, Set.of("DRAFT"), "PENDING")).thenReturn(Optional.of("DRAFT"));

        service(true).publishTopic(new Viewer(AUTHOR_ID, false, false), TOPIC_ID);

        verify(topics).changeStatus(TOPIC_ID, Set.of("DRAFT"), "PENDING");
        verifyNoInteractions(growth);
    }

    @Test
    void publishRejectsTopicsThatAreNotDrafts() {
        stubTopic(topic("PUBLISHED"));
        ForumTopicService service = service(false);

        assertThrows(BusinessException.class, () -> service.publishTopic(new Viewer(AUTHOR_ID, false, false), TOPIC_ID));
    }

    // ---------- 编辑 ----------

    @Test
    void refusesToEditALockedPublishedTopic() {
        stubTopic(topic("PUBLISHED", true, "DISCUSSION", null));
        ForumTopicService service = service(false);
        UpdateTopic patch = updateCommand("新标题", null, null);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateTopic(new Viewer(AUTHOR_ID, false, false), TOPIC_ID, patch));
        assertEquals(403, error.getStatus());
    }

    @Test
    void refusesToMoveAPublishedTopicToAnotherBoard() {
        stubTopic(topic("PUBLISHED"));
        ForumTopicService service = service(false);
        UpdateTopic patch = updateCommand(null, "other-board", null);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateTopic(new Viewer(AUTHOR_ID, false, false), TOPIC_ID, patch));
        assertEquals(400, error.getStatus());
    }

    @Test
    void editingARejectedTopicResubmitsItAutomatically() {
        stubTopic(topic("REJECTED"));
        when(topics.changeStatus(TOPIC_ID, Set.of("REJECTED"), "PENDING")).thenReturn(Optional.of("REJECTED"));

        service(true).updateTopic(new Viewer(AUTHOR_ID, false, false), TOPIC_ID, updateCommand("改好了", null, null));

        verify(topics).changeStatus(TOPIC_ID, Set.of("REJECTED"), "PENDING");
    }

    @Test
    void refusesToEditSomeoneElsesTopic() {
        stubTopic(topic("PUBLISHED"));
        ForumTopicService service = service(false);
        UpdateTopic patch = updateCommand("篡改", null, null);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.updateTopic(new Viewer(AUTHOR_ID + 1, false, false), TOPIC_ID, patch));
        assertEquals(403, error.getStatus());
    }

    @Test
    void deletingAnAlreadyDeletedTopicIsNotFound() {
        stubTopic(topic("DELETED"));
        ForumTopicService service = service(false);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.deleteOwnTopic(AUTHOR_ID, TOPIC_ID));
        assertEquals(404, error.getStatus());
    }

    // ---------- 可见性 ----------

    @Test
    void draftsAreVisibleToTheirAuthorOnly() {
        stubTopic(topic("DRAFT"));
        ForumTopicService service = service(false);

        assertEquals("DRAFT", service.getTopic(TOPIC_ID, new Viewer(AUTHOR_ID, false, false), null).status());

        Viewer stranger = new Viewer(AUTHOR_ID + 1, false, false);
        BusinessException error = assertThrows(BusinessException.class,
                () -> service.getTopic(TOPIC_ID, stranger, null));
        assertEquals(404, error.getStatus(), "他人看草稿必须是 404 而不是 403，避免泄露存在性");
    }

    @Test
    void takenDownOrRejectedTopicsRemainReadableByTheirAuthorButNotStrangers() {
        stubTopic(topic("REJECTED"));
        ForumTopicService service = service(false);
        Viewer author = new Viewer(AUTHOR_ID, false, false);
        Viewer stranger = new Viewer(AUTHOR_ID + 1, false, false);

        assertEquals("REJECTED", service.getTopic(TOPIC_ID, author, null).status());
        assertThrows(BusinessException.class, () -> service.getTopic(TOPIC_ID, stranger, null));
    }

    // ---------- 封禁作者的帖子：链接还在，内容换成屏蔽提示 ----------

    /** 别人看到的是屏蔽提示：标题、正文、封面、标签、投票都不下发，别人的回复照常（见 ForumReplyServiceTest）。 */
    @Test
    void masksABannedAuthorsTopicForOrdinaryViewers() {
        stubTopic(bannedAuthorTopic());
        when(tags.listByTopicIds(any())).thenReturn(Map.of(TOPIC_ID, List.of(
                new ForumTagPersistencePort.LabelRecord(1L, "TAG", "标签"))));

        var detail = service(false).getTopic(TOPIC_ID, new Viewer(AUTHOR_ID + 1, false, false), null);

        assertTrue(detail.authorBanned());
        assertTrue(detail.contentMasked());
        assertEquals("", detail.title());
        assertEquals("", detail.contentHtml());
        assertEquals("", detail.coverImage());
        assertTrue(detail.labels().isEmpty());
        assertEquals(null, detail.poll());
        verifyNoInteractions(polls);
    }

    /** 版主要据此处理：看得到原文，同时知道作者已被封禁。 */
    @Test
    void boardModeratorsStillReadABannedAuthorsTopic() {
        ForumModeratorPersistencePort moderators = mock(ForumModeratorPersistencePort.class);
        long moderatorId = AUTHOR_ID + 5;
        when(moderators.isModerator(3L, moderatorId)).thenReturn(true);
        stubTopic(bannedAuthorTopic());

        var detail = service(false, moderators).getTopic(TOPIC_ID, new Viewer(moderatorId, false, false), null);

        assertTrue(detail.authorBanned());
        assertEquals(false, detail.contentMasked());
        assertEquals("标题", detail.title());
        assertEquals("<p>正文</p>", detail.contentHtml());
    }

    /** 表态的对象别人已经看不到了：不能再投票、收藏；取消已有的收藏不受影响。 */
    @Test
    void refusesToVoteOnOrFavoriteABannedAuthorsTopic() {
        stubTopic(bannedAuthorTopic());
        ForumTopicService service = service(false);

        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.votePoll(TOPIC_ID, new Viewer(AUTHOR_ID + 1, false, false), List.of(1L))).getStatus());
        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.setFavorite(TOPIC_ID, new Viewer(AUTHOR_ID + 1, false, false), true)).getStatus());
        verify(topics, never()).addFavorite(anyLong(), anyLong());

        when(topics.hasFavorite(TOPIC_ID, AUTHOR_ID + 1)).thenReturn(true);
        when(topics.removeFavorite(TOPIC_ID, AUTHOR_ID + 1))
                .thenReturn(Optional.of(new ForumTopicPersistencePort.ReactionResult(false, 0)));
        assertEquals(false, service.setFavorite(TOPIC_ID, new Viewer(AUTHOR_ID + 1, false, false), false).active());
    }

    /** 版主要能打开待审的帖子，否则前台的"通过/驳回"按钮永远到不了。 */
    @Test
    void boardModeratorsCanOpenPendingAndRejectedTopicsOfTheirBoard() {
        ForumModeratorPersistencePort moderators = mock(ForumModeratorPersistencePort.class);
        long moderatorId = AUTHOR_ID + 5;
        when(moderators.isModerator(3L, moderatorId)).thenReturn(true);
        Viewer moderator = new Viewer(moderatorId, false, false);

        stubTopic(topic("PENDING"));
        assertEquals("PENDING", service(false, moderators).getTopic(TOPIC_ID, moderator, null).status());

        stubTopic(topic("REJECTED"));
        assertEquals("REJECTED", service(false, moderators).getTopic(TOPIC_ID, moderator, null).status());
    }

    @Test
    void moderatorsOfOtherBoardsStillGet404() {
        ForumModeratorPersistencePort moderators = mock(ForumModeratorPersistencePort.class);
        // 是别的版块的版主：isModerator 对本版返回 false
        when(moderators.isModerator(anyLong(), anyLong())).thenReturn(false);
        stubTopic(topic("PENDING"));

        assertEquals(404, assertThrows(BusinessException.class, () -> service(false, moderators)
                .getTopic(TOPIC_ID, new Viewer(AUTHOR_ID + 5, false, false), null)).getStatus());
    }

    /** 草稿是作者没发布的东西，治理方也不该看到。 */
    @Test
    void draftsStayInvisibleToModerators() {
        ForumModeratorPersistencePort moderators = mock(ForumModeratorPersistencePort.class);
        when(moderators.isModerator(anyLong(), anyLong())).thenReturn(true);
        stubTopic(topic("DRAFT"));

        assertThrows(BusinessException.class, () -> service(false, moderators)
                .getTopic(TOPIC_ID, new Viewer(AUTHOR_ID + 5, false, false), null));
    }

    // ---------- 浏览量去重 ----------

    @Test
    void countsAViewOnlyOnTheFirstHitPerViewerPerDay() {
        stubTopic(topic("PUBLISHED"));
        when(topics.recordUniqueView(TOPIC_ID, "u7", BUSINESS_TODAY)).thenReturn(true, false);
        ForumTopicService service = service(false);
        Viewer viewer = new Viewer(AUTHOR_ID, false, false);

        service.getTopic(TOPIC_ID, viewer, "u7");
        service.getTopic(TOPIC_ID, viewer, "u7");

        verify(topics, times(2)).recordUniqueView(TOPIC_ID, "u7", BUSINESS_TODAY);
        verify(topics, never()).tryMarkViewed(anyLong(), any(), any());
        verify(topics, never()).increaseViewCount(anyLong());
    }

    @Test
    void doesNotCountViewsForNonPublishedTopics() {
        stubTopic(topic("DRAFT"));

        service(false).getTopic(TOPIC_ID, new Viewer(AUTHOR_ID, false, false), "u7");

        verify(topics, never()).recordUniqueView(anyLong(), any(), any());
        verify(topics, never()).increaseViewCount(anyLong());
    }

    // ---------- 采纳回答 ----------

    @Test
    void acceptingAnAnswerNotifiesTheReplyAuthor() {
        stubTopic(topic("PUBLISHED", false, "QUESTION", null));
        when(replies.findPublishedById(99L)).thenReturn(Optional.of(reply(99L, 12L, null)));
        when(topics.acceptReply(TOPIC_ID, 99L)).thenReturn(true);

        service(false).acceptReply(TOPIC_ID, 99L, AUTHOR_ID);

        ArgumentCaptor<ForumNotification> captor = ArgumentCaptor.forClass(ForumNotification.class);
        verify(notifications).publish(captor.capture());
        assertEquals(12L, captor.getValue().recipientId());
        assertEquals(ForumNotificationPort.TYPE_ACCEPT, captor.getValue().type());
    }

    @Test
    void onlyTheAskerCanAcceptAnAnswer() {
        stubTopic(topic("PUBLISHED", false, "QUESTION", null));
        ForumTopicService service = service(false);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.acceptReply(TOPIC_ID, 99L, AUTHOR_ID + 1));
        assertEquals(403, error.getStatus());
    }

    @Test
    void discussionTopicsCannotAcceptAnswers() {
        stubTopic(topic("PUBLISHED"));
        ForumTopicService service = service(false);

        assertThrows(BusinessException.class, () -> service.acceptReply(TOPIC_ID, 99L, AUTHOR_ID));
    }

    @Test
    void refusesToAcceptAnswerTwice() {
        stubTopic(topic("PUBLISHED", false, "QUESTION", 55L));
        ForumTopicService service = service(false);

        assertThrows(BusinessException.class, () -> service.acceptReply(TOPIC_ID, 99L, AUTHOR_ID));
    }

    @Test
    void refusesToAcceptOwnReplyOrANestedOne() {
        stubTopic(topic("PUBLISHED", false, "QUESTION", null));
        ForumTopicService selfService = service(false);
        when(replies.findPublishedById(99L)).thenReturn(Optional.of(reply(99L, AUTHOR_ID, null)));
        assertThrows(BusinessException.class, () -> selfService.acceptReply(TOPIC_ID, 99L, AUTHOR_ID));

        when(replies.findPublishedById(99L)).thenReturn(Optional.of(reply(99L, 12L, 5L)));
        assertThrows(BusinessException.class, () -> selfService.acceptReply(TOPIC_ID, 99L, AUTHOR_ID));
        verify(topics, never()).acceptReply(anyLong(), anyLong());
    }

    // ---------- @ 提及 ----------

    @Test
    @SuppressWarnings("unchecked")
    void publishingATopicNotifiesMentionedUsers() {
        stubBoard();
        when(topics.insertTopic(any())).thenReturn(TOPIC_ID);
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic("PUBLISHED")));
        long mentioned = 31L;
        when(authors.findByIds(any())).thenReturn(Map.of(
                mentioned, new AuthorSummary(mentioned, "被提及的人", "")));
        CreateTopic command = new CreateTopic("chat", "标题",
                "<p>问问 <span data-mention=\"31\">@某人</span></p>",
                TopicType.DISCUSSION, null, null, List.of(), null, null, false);

        service(false).createTopic(new Viewer(AUTHOR_ID, false, false), command);

        ArgumentCaptor<List<ForumNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notifications).publishAll(captor.capture());
        assertEquals(List.of(mentioned), captor.getValue().stream().map(ForumNotification::recipientId).toList());
        assertEquals(ForumNotificationPort.TYPE_MENTION, captor.getValue().getFirst().type());
    }

    @Test
    void draftsDoNotFireMentionNotificationsUntilPublished() {
        stubBoard();
        stubInsertReturning("DRAFT");
        CreateTopic command = new CreateTopic("chat", "标题",
                "<p><span data-mention=\"31\">@某人</span></p>",
                TopicType.DISCUSSION, null, null, List.of(), null, null, true);

        service(false).createTopic(new Viewer(AUTHOR_ID, false, true), command);

        verifyNoInteractions(notifications);
    }

    // ---------- 版块发帖门槛（老站 plate 的 add_limit） ----------

    @Test
    void vipOnlyBoardRejectsPlainMembersButLetsVipAndStaffThrough() {
        stubBoardWithAccess("VIP");
        ForumTopicService service = service(false);

        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.createTopic(new Viewer(AUTHOR_ID, false, false), createCommand(false))).getStatus());

        stubInsertReturning("PUBLISHED");
        service.createTopic(new Viewer(AUTHOR_ID, true, false), createCommand(false));
        // 管理员即便不是 VIP 也进得去：门槛是运营手段，不该挡住站务
        service.createTopic(new Viewer(AUTHOR_ID, false, true), createCommand(false));
        verify(topics, times(2)).insertTopic(any());
    }

    @Test
    void moderatorOnlyBoardAsksTheModeratorGrantNotTheVipFlag() {
        stubBoardWithAccess("MODERATOR");
        ForumModeratorPersistencePort moderators = mock(ForumModeratorPersistencePort.class);
        ForumTopicService service = service(false, moderators);

        // VIP 不等于版主，公告版这类版块只认任命
        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.createTopic(new Viewer(AUTHOR_ID, true, false), createCommand(false))).getStatus());

        when(moderators.isModerator(3L, AUTHOR_ID)).thenReturn(true);
        stubInsertReturning("PUBLISHED");
        service.createTopic(new Viewer(AUTHOR_ID, false, false), createCommand(false));
        verify(topics).insertTopic(any());
    }

    @Test
    void movingADraftMustCheckTheDestinationPostingGate() {
        stubTopic(topic("DRAFT"));
        stubBoardWithAccess("MODERATOR");
        var service = service(false);
        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.updateTopic(new Viewer(AUTHOR_ID, false, false), TOPIC_ID, updateCommand(null, "chat", null))).getStatus());
        verify(topics, never()).updateContent(anyLong(), any());
    }

    @Test
    void publishingAnExistingDraftMustRecheckTheCurrentBoardGate() {
        stubTopic(topic("DRAFT"));
        stubBoardWithAccess("VIP");
        when(topics.changeStatus(TOPIC_ID, Set.of("DRAFT"), "PUBLISHED")).thenReturn(Optional.of("DRAFT"));
        var service = service(false);
        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.publishTopic(new Viewer(AUTHOR_ID, false, false), TOPIC_ID)).getStatus());
        verify(topics, never()).changeStatus(anyLong(), any(), any());
    }

    @Test
    void aMutedAuthorCannotPublishOrEditAnEarlierTopic() {
        stubTopic(topic("DRAFT"));
        when(sanctions.findActiveMute(AUTHOR_ID)).thenReturn(Optional.of(new UserSanctionQuery.ActiveMute(null, "test mute")));
        var service = service(false);
        var actor = new Viewer(AUTHOR_ID, false, false);
        assertThrows(BusinessException.class, () -> service.publishTopic(actor, TOPIC_ID));
        assertThrows(BusinessException.class, () -> service.updateTopic(actor, TOPIC_ID, updateCommand("新标题", null, null)));
        verify(topics, never()).changeStatus(anyLong(), any(), any());
        verify(topics, never()).updateContent(anyLong(), any());
    }

    @Test
    void vipCanPublishExistingDraftButDisabledBoardsRejectPublication() {
        stubTopic(topic("DRAFT"));
        stubBoardWithAccess("VIP");
        when(topics.changeStatus(TOPIC_ID, Set.of("DRAFT"), "PUBLISHED")).thenReturn(Optional.of("DRAFT"));
        var service = service(false);
        service.publishTopic(new Viewer(AUTHOR_ID, true, false), TOPIC_ID);
        when(boards.findActiveBySlug("chat")).thenReturn(Optional.empty());
        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.publishTopic(new Viewer(AUTHOR_ID, true, false), TOPIC_ID)).getStatus());
        verify(topics, times(1)).changeStatus(anyLong(), any(), any());
    }

    // ---------- fixtures ----------

    private void stubBoard() {
        stubBoardWithAccess("SIGNIN");
    }

    private void stubBoardWithAccess(String postAccess) {
        when(boards.findActiveBySlug("chat")).thenReturn(Optional.of(
                new BoardRecord(3L, "chat", "聊天灌水", "", "", null, "", "", "PUBLIC", postAccess, 0, 0, 0, null)));
    }

    private void stubInsertReturning(String status) {
        when(topics.insertTopic(any())).thenReturn(TOPIC_ID);
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(status)));
    }

    private void stubTopic(TopicRecord record) {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(record));
        when(topics.findByIdForUpdate(TOPIC_ID)).thenReturn(Optional.of(record));
    }

    private static CreateTopic createCommand(boolean draft) {
        return new CreateTopic("chat", "标题", "<p>正文</p>",
                TopicType.DISCUSSION, null, null, List.of(), null, null, draft);
    }

    private static UpdateTopic updateCommand(String title, String boardSlug, TopicType type) {
        return new UpdateTopic(boardSlug, title, null, type, null, null, List.of(), null, null);
    }

    private static TopicRecord topic(String status) {
        return topic(status, false, "DISCUSSION", null);
    }

    private static TopicRecord topic(String status, boolean locked, String type, Long acceptedReplyId) {
        return new TopicRecord(TOPIC_ID, 3L, "chat", "聊天灌水", AUTHOR_ID, type, acceptedReplyId,
                "标题", "<p>正文</p>", "", status, "PUBLIC", locked, "NONE", false,
                0, 0, 0, 0, 0, "PUBLIC", Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, List.of(), true);
    }

    private static ReplyRecord reply(long id, long authorId, Long parentReplyId) {
        return new ReplyRecord(id, TOPIC_ID, authorId, parentReplyId, null, 1, "<p>答</p>", 0, false, Instant.EPOCH, true);
    }

    /** 已发布、带封面的帖子，作者账号已被封禁 */
    private static TopicRecord bannedAuthorTopic() {
        return new TopicRecord(TOPIC_ID, 3L, "chat", "聊天灌水", AUTHOR_ID, "DISCUSSION", null,
                "标题", "<p>正文</p>", "/cover.png", "PUBLISHED", "PUBLIC", false, "NONE", false,
                0, 0, 0, 0, 0, "PUBLIC", Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, List.of(), false);
    }

    private static ForumTopicPersistencePort.NewTopic argThatStatus(String status) {
        return org.mockito.ArgumentMatchers.argThat(candidate -> candidate != null && status.equals(candidate.status()));
    }

    /**
     * cutoff 取自业务时钟而非 {@code LocalDate.now()}：两者在开发机上恰好相同，
     * 但部署到 UTC 容器时日界线会差 8 小时，可能删掉业务上仍算「今天」的去重标记。
     * 这里用固定的业务日期断言，才能真正锁住「用的是业务时钟」。
     */
    @Test
    void purgingViewMarksKeepsOnlyRecentDays() {
        var subjectSummaries = mock(ForumSubjectSummaryPort.class);
        new ForumTopicMaintenance(topics, subjectSummaries, businessClock(), runImmediatelyTaskLock()).purgeStaleViewMarks();

        verify(topics).purgeViewMarksBefore(BUSINESS_TODAY.minusDays(1));
    }

    @Test
    void refreshingSubjectDiscoverySummaryRunsUnderMaintenanceLease() {
        var subjectSummaries = mock(ForumSubjectSummaryPort.class);
        var runner = mock(ScheduledTaskRunner.class);
        when(runner.tryRun(eq("forum:subject-summary-refresh"), any(), any())).thenAnswer(invocation -> {
            invocation.getArgument(2, Runnable.class).run();
            return true;
        });

        new ForumTopicMaintenance(topics, subjectSummaries, businessClock(), runner).refreshSubjectDiscoverySummary();

        verify(runner).tryRun(eq("forum:subject-summary-refresh"), any(), any());
        verify(subjectSummaries).refreshSubjectDiscoverySummary();
    }

    @Test
    void aMemberReadsThePollAfterMeetingBothBoardAndTopicRequirements() {
        var restricted = new TopicRecord(TOPIC_ID, 3L, "chat", "聊天", AUTHOR_ID, "DISCUSSION", null,
                "标题", "<p>正文</p>", "", "PUBLISHED", "REPLY", false, "NONE", false,
                0, 0, 0, 0, 0, "VIP", Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, List.of(), true);
        stubTopic(restricted);
        var voter = new Viewer(AUTHOR_ID + 1, true, false);
        var service = service(false);
        var gate = service.getTopic(TOPIC_ID, voter, null);
        assertEquals("REPLY", gate.viewAccess());
        assertEquals(false, gate.accessible());
        assertEquals("VIP", service.getTopic(TOPIC_ID, Viewer.GUEST, null).viewAccess());
        assertEquals("REPLY", service.getTopic(TOPIC_ID, Viewer.GUEST, null).topicViewAccess());
        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.votePoll(TOPIC_ID, voter, List.of(1L))).getStatus());

        when(replies.hasUserReplied(TOPIC_ID, voter.id())).thenReturn(true);
        when(polls.findByTopicId(TOPIC_ID)).thenReturn(Optional.of(new ForumPollPersistencePort.PollRecord(
                99L, TOPIC_ID, "SINGLE", null, 0, List.of(
                        new ForumPollPersistencePort.PollOptionRecord(1L, "选项", 0)))));
        assertTrue(service.getTopic(TOPIC_ID, voter, null).accessible());
        service.votePoll(TOPIC_ID, voter, List.of(1L));
        verify(polls).vote(99L, voter.id(), List.of(1L));
    }

    @Test
    void listMineRejectsAnUnknownStatusFilter() {
        ForumTopicService service = service(false);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.listMine(AUTHOR_ID, "NOT_A_STATUS", null, 20));
        assertEquals(400, error.getStatus());
    }

    @Test
    void listMineNeverExposesDeletedTopics() {
        when(topics.listByAuthor(eq(AUTHOR_ID), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                .thenReturn(List.of());

        service(false).listMine(AUTHOR_ID, null, null, 20);

        ArgumentCaptor<java.util.Collection<String>> captor = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(topics).listByAuthor(eq(AUTHOR_ID), captor.capture(), any(), org.mockito.ArgumentMatchers.anyInt(), any());
        assertTrue(captor.getValue().stream().noneMatch("DELETED"::equals));
    }

    @Test
    void getTopicChecksBoardModeratorAtMostOnceForAuthenticatedNonAuthorViewer() {
        ForumModeratorPersistencePort moderators = mock(ForumModeratorPersistencePort.class);
        long viewerId = AUTHOR_ID + 11;
        when(moderators.isModerator(3L, viewerId)).thenReturn(false);
        stubTopic(topic("PUBLISHED"));
        when(topics.recordUniqueView(TOPIC_ID, "u18", BUSINESS_TODAY)).thenReturn(true);

        var service = service(false, moderators);
        var detail = service.getTopic(TOPIC_ID, new Viewer(viewerId, false, false), "u18");

        assertEquals("PUBLISHED", detail.status());
        assertTrue(detail.accessible());
        assertEquals("<p>正文</p>", detail.contentHtml());
        verify(topics, times(1)).recordUniqueView(TOPIC_ID, "u18", BUSINESS_TODAY);
        verify(moderators, times(1)).isModerator(3L, viewerId);

        ForumModeratorPersistencePort bannedModerators = mock(ForumModeratorPersistencePort.class);
        long ordinaryViewerId = AUTHOR_ID + 12;
        long boardModeratorId = AUTHOR_ID + 13;
        when(bannedModerators.isModerator(3L, ordinaryViewerId)).thenReturn(false);
        when(bannedModerators.isModerator(3L, boardModeratorId)).thenReturn(true);
        stubTopic(bannedAuthorTopic());

        var bannedService = service(false, bannedModerators);
        var maskedDetail = bannedService.getTopic(TOPIC_ID, new Viewer(ordinaryViewerId, false, false), null);
        assertTrue(maskedDetail.contentMasked());
        assertEquals("", maskedDetail.contentHtml());
        verify(bannedModerators, times(1)).isModerator(3L, ordinaryViewerId);

        var moderatorDetail = bannedService.getTopic(TOPIC_ID, new Viewer(boardModeratorId, false, false), null);
        assertEquals(false, moderatorDetail.contentMasked());
        assertEquals("<p>正文</p>", moderatorDetail.contentHtml());
        verify(bannedModerators, times(1)).isModerator(3L, boardModeratorId);
    }

    @Test
    void deactivatedBoardsHideTopicsFromVisitorsWhilePreservingLabelsOnPartialPatch() {
        TopicRecord inHiddenBoard = new TopicRecord(TOPIC_ID, 3L, "chat", "聊天灌水", AUTHOR_ID, "DISCUSSION", null,
                "标题", "<p>正文</p>", "", "PUBLISHED", "PUBLIC", false, "NONE", false,
                0, 0, 0, 0, 0, "PUBLIC", Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, List.of(), true, false);
        stubTopic(inHiddenBoard);
        ForumTopicService service = service(false);

        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.getTopic(TOPIC_ID, Viewer.GUEST, "guest-1")).getStatus());
        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.getTopic(TOPIC_ID, new Viewer(AUTHOR_ID + 99, true, false), "u-99")).getStatus());
        assertEquals("PUBLISHED", service.getTopic(TOPIC_ID, new Viewer(AUTHOR_ID, false, false), null).status());

        stubTopic(topic("PUBLISHED"));
        UpdateTopic titleOnlyPatch = new UpdateTopic(null, "只改标题不丢标签", null, null, null, null, null, null, null);
        service.updateTopic(new Viewer(AUTHOR_ID, false, false), TOPIC_ID, titleOnlyPatch);
        verify(tags, never()).unbindAllFromTopic(TOPIC_ID);
    }

    @Test
    void createAndUpdateTopicBatchLabelUpsertsInOneCall() {
        stubBoard();
        stubInsertReturning("PUBLISHED");
        List<ForumTagPersistencePort.LabelInput> createdLabels = List.of(
                new ForumTagPersistencePort.LabelInput("TOPIC", "攻略"),
                new ForumTagPersistencePort.LabelInput("TAG", "新人"),
                new ForumTagPersistencePort.LabelInput("TAG", "进阶")
        );
        when(tags.upsertBatch(createdLabels, AUTHOR_ID)).thenReturn(List.of(101L, 102L, 103L));

        ForumTopicService service = service(false);
        Viewer actor = new Viewer(AUTHOR_ID, false, false);
        CreateTopic create = new CreateTopic("chat", "多标签帖子", "<p>正文内容</p>",
                TopicType.DISCUSSION, null, "#攻略", List.of("新人", "#进阶", "新人"), null, null, false);
        service.createTopic(actor, create);

        verify(tags, times(1)).upsertBatch(createdLabels, AUTHOR_ID);
        verify(tags, never()).upsert(any(), any(), anyLong());
        verify(tags).bindToTopic(TOPIC_ID, List.of(101L, 102L, 103L));

        stubTopic(topic("PUBLISHED"));
        when(topics.updateContent(eq(TOPIC_ID), any())).thenReturn(true);
        List<ForumTagPersistencePort.LabelInput> updatedLabels = List.of(
                new ForumTagPersistencePort.LabelInput("TOPIC", "复盘"),
                new ForumTagPersistencePort.LabelInput("TAG", "精华")
        );
        when(tags.upsertBatch(updatedLabels, AUTHOR_ID)).thenReturn(List.of(201L, 202L));

        UpdateTopic update = new UpdateTopic(null, "更新标题", null, null, null, "复盘", List.of("精华"), null, null);
        service.updateTopic(actor, TOPIC_ID, update);

        verify(tags, times(1)).upsertBatch(updatedLabels, AUTHOR_ID);
        verify(tags).unbindAllFromTopic(TOPIC_ID);
        verify(tags).bindToTopic(TOPIC_ID, List.of(201L, 202L));
    }
}
