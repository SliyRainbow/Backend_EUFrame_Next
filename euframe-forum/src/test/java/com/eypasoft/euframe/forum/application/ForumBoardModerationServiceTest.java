package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase;
import com.eypasoft.euframe.forum.application.port.in.ManageForumUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort.AdminBoardRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort.BoardRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import com.eypasoft.euframe.forum.application.port.out.ForumModeratorApplicationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumModeratorPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumModeratorPersistencePort.ModeratorRow;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort.ReplyRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 版主治理的判权边界：只能动自己版块的内容，全站置顶不让碰，
 * 处置本身仍复用管理端实现（这里只验证是否放行/拦截与转发参数）。
 */
class ForumBoardModerationServiceTest {

    private static final long BOARD_ID = 5L;
    private static final long OTHER_BOARD_ID = 6L;
    private static final long TOPIC_ID = 42L;
    private static final long MODERATOR_ID = 7L;
    private static final long OUTSIDER_ID = 8L;

    private ManageForumUseCase admin;
    private ForumModeratorPersistencePort moderators;
    private ForumBoardPersistencePort boards;
    private ForumTopicPersistencePort topics;
    private ForumReplyPersistencePort replies;
    private ForumAuthorDirectoryPort people;
    private ForumBoardModerationService service;

    private ForumModerationAuditPort audit;
    private ForumNotificationPort notifications;
    private ForumTopicUseCase forumTopics;
    private ForumModeratorApplicationPort applications;

    @BeforeEach
    void setUp() {
        admin = mock(ManageForumUseCase.class);
        moderators = mock(ForumModeratorPersistencePort.class);
        boards = mock(ForumBoardPersistencePort.class);
        topics = mock(ForumTopicPersistencePort.class);
        replies = mock(ForumReplyPersistencePort.class);
        people = mock(ForumAuthorDirectoryPort.class);
        audit = mock(ForumModerationAuditPort.class);
        notifications = mock(ForumNotificationPort.class);
        forumTopics = mock(ForumTopicUseCase.class);
        applications = mock(ForumModeratorApplicationPort.class);
        when(moderators.isModerator(BOARD_ID, MODERATOR_ID)).thenReturn(true);
        service = new ForumBoardModerationService(admin, new ForumModeratorAuthority(moderators),
                moderators, boards, topics, replies, people,
                audit, notifications, forumTopics, applications);
    }

    // ---------- 判权 ----------

    @Test
    void moderatorCanLockTopicInOwnBoard() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(BOARD_ID, "NONE", "PUBLISHED")));

        service.lockTopic(TOPIC_ID, true, MODERATOR_ID, false);

        verify(admin).moderateTopic(TOPIC_ID,
                new ManageForumUseCase.TopicModeration(null, null, true), MODERATOR_ID);
    }

    @Test
    void moderatorCannotTouchTopicInOtherBoard() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(OTHER_BOARD_ID, "NONE", "PUBLISHED")));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.lockTopic(TOPIC_ID, true, MODERATOR_ID, false));

        assertEquals(403, error.getStatus());
        verifyNoInteractions(admin);
    }

    @Test
    void plainUserIsRejected() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(BOARD_ID, "NONE", "PUBLISHED")));

        assertThrows(BusinessException.class, () -> service.hideTopic(TOPIC_ID, "广告", OUTSIDER_ID, false));
        verifyNoInteractions(admin);
    }

    @Test
    void siteWideAdminNeedsNoBoardGrant() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(OTHER_BOARD_ID, "GLOBAL", "PUBLISHED")));

        service.pinTopicInBoard(TOPIC_ID, false, OUTSIDER_ID, true);

        verify(admin).moderateTopic(TOPIC_ID,
                new ManageForumUseCase.TopicModeration("NONE", null, null), OUTSIDER_ID);
        verifyNoInteractions(moderators);
    }

    /** 版主动了全站置顶就等于替管理员取消了全站曝光，必须挡住。 */
    @Test
    void moderatorCannotChangeGloballyPinnedTopic() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(BOARD_ID, "GLOBAL", "PUBLISHED")));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.pinTopicInBoard(TOPIC_ID, true, MODERATOR_ID, false));

        assertEquals(403, error.getStatus());
        verifyNoInteractions(admin);
    }

    @Test
    void boardPinUsesBoardScopeNotGlobal() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(BOARD_ID, "NONE", "PUBLISHED")));

        service.pinTopicInBoard(TOPIC_ID, true, MODERATOR_ID, false);

        verify(admin).moderateTopic(TOPIC_ID,
                new ManageForumUseCase.TopicModeration("BOARD", null, null), MODERATOR_ID);
    }

    @Test
    void reviewMapsApprovalToDecision() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(BOARD_ID, "NONE", "PENDING")));

        service.reviewTopic(TOPIC_ID, false, "标题党", MODERATOR_ID, false);

        verify(admin).reviewTopic(TOPIC_ID, ManageForumUseCase.ReviewDecision.REJECT, "标题党", MODERATOR_ID);
    }

    @Test
    void missingTopicIs404BeforeAuthorityCheck() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.empty());

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.deleteTopic(TOPIC_ID, null, MODERATOR_ID, false));

        assertEquals(404, error.getStatus());
        verifyNoInteractions(admin);
    }

    // ---------- 回复 ----------

    @Test
    void replyDeleteJudgedByOwningTopicBoard() {
        when(replies.findPublishedById(99L)).thenReturn(Optional.of(reply(99L, TOPIC_ID)));
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(BOARD_ID, "NONE", "PUBLISHED")));

        service.deleteReply(99L, "刷屏", MODERATOR_ID, false);

        verify(admin).deleteReply(99L, "刷屏", MODERATOR_ID);
    }

    @Test
    void replyDeleteRejectedOutsideOwnBoard() {
        when(replies.findPublishedById(99L)).thenReturn(Optional.of(reply(99L, TOPIC_ID)));
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(OTHER_BOARD_ID, "NONE", "PUBLISHED")));

        assertThrows(BusinessException.class, () -> service.deleteReply(99L, null, MODERATOR_ID, false));
        verify(admin, never()).deleteReply(anyLong(), anyString(), anyLong());
    }

    // ---------- 移动版块 ----------

    /**
     * 只校验源版块是不够的：那样版主可以把帖子塞进自己管不到的版块，
     * 等于借移动绕过了判权（帖子从此不在他的辖区，但已经被他挪走了）。
     */
    @Test
    void moveRequiresAuthorityOnTheTargetBoardToo() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(BOARD_ID, "NONE", "PUBLISHED")));
        when(boards.findActiveBySlug("newcomer")).thenReturn(Optional.of(board(OTHER_BOARD_ID, "newcomer")));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.moveTopic(TOPIC_ID, "Newcomer", MODERATOR_ID, false));

        assertEquals(403, error.getStatus());
        verify(topics, never()).moveToBoard(anyLong(), anyLong());
    }

    @Test
    void moveRecomputesCountersAuditsAndTellsTheAuthor() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(BOARD_ID, "NONE", "PUBLISHED")));
        when(boards.findActiveBySlug("newcomer")).thenReturn(Optional.of(board(OTHER_BOARD_ID, "newcomer")));
        when(moderators.isModerator(OTHER_BOARD_ID, MODERATOR_ID)).thenReturn(true);
        when(topics.moveToBoard(TOPIC_ID, OTHER_BOARD_ID)).thenReturn(true);

        service.moveTopic(TOPIC_ID, "newcomer", MODERATOR_ID, false);

        verify(topics).moveToBoard(TOPIC_ID, OTHER_BOARD_ID);
        verify(audit).append("TOPIC", TOPIC_ID, MODERATOR_ID, "MOVE_BOARD", "water -> newcomer");
        verify(notifications).publish(any());
    }

    @Test
    void moveToTheSameBoardIsRejectedBeforeTouchingCounters() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(BOARD_ID, "NONE", "PUBLISHED")));
        when(boards.findActiveBySlug("water")).thenReturn(Optional.of(board(BOARD_ID, "water")));

        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.moveTopic(TOPIC_ID, "water", MODERATOR_ID, false)).getStatus());
        verify(topics, never()).moveToBoard(anyLong(), anyLong());
    }

    // ---------- 精彩回复 ----------

    @Test
    void highlightAuditsAndNotifiesTheReplyAuthorOnlyWhenTurnedOn() {
        when(replies.findPublishedById(99L)).thenReturn(Optional.of(reply(99L, TOPIC_ID)));
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(BOARD_ID, "NONE", "PUBLISHED")));
        when(replies.setHighlighted(anyLong(), anyBoolean())).thenReturn(true);

        service.highlightReply(99L, true, MODERATOR_ID, false);
        verify(audit).append("REPLY", 99L, MODERATOR_ID, "HIGHLIGHT", "topic=" + TOPIC_ID);
        verify(notifications).publish(any());

        service.highlightReply(99L, false, MODERATOR_ID, false);
        verify(audit).append("REPLY", 99L, MODERATOR_ID, "UNHIGHLIGHT", "topic=" + TOPIC_ID);
        // 取消精彩不该再打扰作者，所以通知总数仍是 1
        verify(notifications, times(1)).publish(any());
    }

    /** 标记没真正落库（状态没变）时不写审计，否则反复点会刷出一串无意义流水。 */
    @Test
    void highlightWithoutAnActualChangeIsNotAudited() {
        when(replies.findPublishedById(99L)).thenReturn(Optional.of(reply(99L, TOPIC_ID)));
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(BOARD_ID, "NONE", "PUBLISHED")));
        when(replies.setHighlighted(anyLong(), anyBoolean())).thenReturn(false);

        service.highlightReply(99L, true, MODERATOR_ID, false);

        verifyNoInteractions(audit, notifications);
    }

    // ---------- 代采纳 ----------

    @Test
    void moderatorAcceptBypassesTheAuthorOnlyRuleAndIsAudited() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(BOARD_ID, "NONE", "PUBLISHED")));

        service.acceptAnswer(TOPIC_ID, 99L, MODERATOR_ID, false);

        verify(forumTopics).acceptReply(TOPIC_ID, 99L, MODERATOR_ID, true);
        verify(audit).append("TOPIC", TOPIC_ID, MODERATOR_ID, "ACCEPT_ANSWER", "reply=99");
    }

    // ---------- 待审队列与版主申请 ----------

    @Test
    void queueIsScopedToModeratedBoardsButUnscopedForAdmins() {
        when(moderators.boardIdsOf(MODERATOR_ID)).thenReturn(List.of(BOARD_ID));

        service.pendingQueue(MODERATOR_ID, false, null, 20);
        verify(forumTopics).listForModeration("PENDING", List.of(BOARD_ID), false, null, 20);

        service.pendingQueue(OUTSIDER_ID, true, null, 20);
        verify(forumTopics).listForModeration("PENDING", List.of(), true, null, 20);
    }

    @Test
    void applyingTwiceIsIdempotentAndCurrentModeratorsAreRejected() {
        when(boards.findActiveBySlug("water")).thenReturn(Optional.of(board(BOARD_ID, "water")));
        when(applications.submit(BOARD_ID, OUTSIDER_ID, "想帮忙")).thenReturn(Optional.of(1L));
        assertTrue(service.applyForModerator("Water", OUTSIDER_ID, "  想帮忙  "));

        when(applications.submit(BOARD_ID, OUTSIDER_ID, "想帮忙")).thenReturn(Optional.empty());
        assertFalse(service.applyForModerator("water", OUTSIDER_ID, "想帮忙"));

        // 已经是版主的人不该再排一次队
        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.applyForModerator("water", MODERATOR_ID, null)).getStatus());
    }

    // ---------- 权限范围 ----------

    @Test
    void scopeListsOnlyModeratedBoardSlugs() {
        when(moderators.boardIdsOf(MODERATOR_ID)).thenReturn(List.of(BOARD_ID));
        when(boards.listAll()).thenReturn(List.of(adminBoard(BOARD_ID, "water"), adminBoard(OTHER_BOARD_ID, "newcomer")));

        var scope = service.myScope(MODERATOR_ID, false);

        assertFalse(scope.siteWide());
        assertEquals(List.of("water"), scope.boardSlugs());
        assertTrue(scope.any());
    }

    @Test
    void scopeForAdminSkipsBoardLookup() {
        var scope = service.myScope(OUTSIDER_ID, true);

        assertTrue(scope.siteWide());
        assertTrue(scope.boardSlugs().isEmpty());
        verifyNoInteractions(boards);
    }

    @Test
    void scopeForGuestIsEmpty() {
        var scope = service.myScope(0L, false);

        assertFalse(scope.any());
        verifyNoInteractions(moderators);
    }

    // ---------- 公开名单 ----------

    @Test
    void boardModeratorsFallBackWhenAccountMissing() {
        when(boards.findActiveBySlug("water")).thenReturn(Optional.of(board(BOARD_ID, "water")));
        when(moderators.listByBoard(BOARD_ID)).thenReturn(
                List.of(new ModeratorRow(BOARD_ID, MODERATOR_ID, 1L, Instant.EPOCH)));
        when(people.findByIds(any())).thenReturn(Map.of());

        var members = service.listBoardModerators("Water");

        assertEquals(1, members.size());
        assertEquals("用户" + MODERATOR_ID, members.get(0).displayName());
        assertEquals("", members.get(0).avatarUrl());
    }

    @Test
    void unknownBoardIs404() {
        when(boards.findActiveBySlug("ghost")).thenReturn(Optional.empty());

        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.listBoardModerators("ghost")).getStatus());
    }

    private static TopicRecord topic(long boardId, String pinnedScope, String status) {
        return new TopicRecord(TOPIC_ID, boardId, "water", "聊天灌水", 3L, "DISCUSSION", null,
                "标题", "<p>正文</p>", "", status, "PUBLIC", false, pinnedScope, false,
                0, 0, 0, 0, 0, "PUBLIC", Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, List.of(), true);
    }

    private static BoardRecord board(long id, String slug) {
        return new BoardRecord(id, slug, slug, "", "", null, "", "", "PUBLIC", "SIGNIN", 0, 0, 0, Instant.EPOCH);
    }

    /** listAll() 走管理投影，与 findActiveBySlug 的记录类型不同。 */
    private static AdminBoardRecord adminBoard(long id, String slug) {
        return new AdminBoardRecord(id, slug, slug, "", "", 0, "ACTIVE", null, "", "", "PUBLIC", "SIGNIN", 0, 0, 0, Instant.EPOCH);
    }

    private static ReplyRecord reply(long id, long topicId) {
        return new ReplyRecord(id, topicId, 11L, null, null, 1, "<p>回复</p>", 0, false, Instant.EPOCH, true);
    }
}
