package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.application.port.in.ManageForumUseCase;
import com.eypasoft.euframe.forum.application.port.in.ManageForumUseCase.ReviewDecision;
import com.eypasoft.euframe.forum.application.port.in.ManageForumUseCase.TopicModeration;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort.ForumNotification;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort.ReplyRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 管理端处置：状态迁移的合法起点、审计落库、审核结果回传作者。 */
class ForumModerationServiceTest {

    private static final long TOPIC_ID = 42L;
    private static final long AUTHOR_ID = 7L;
    private static final long OPERATOR_ID = 99L;

    private ForumBoardPersistencePort boards;
    private ForumTopicPersistencePort topics;
    private ForumReplyPersistencePort replies;
    private ForumModerationAuditPort audit;
    private ForumAuthorDirectoryPort authors;
    private ForumGrowthPort growth;
    private ForumNotificationPort notifications;
    private ForumModerationService service;

    @BeforeEach
    void setUp() {
        boards = mock(ForumBoardPersistencePort.class);
        topics = mock(ForumTopicPersistencePort.class);
        replies = mock(ForumReplyPersistencePort.class);
        audit = mock(ForumModerationAuditPort.class);
        authors = mock(ForumAuthorDirectoryPort.class);
        growth = mock(ForumGrowthPort.class);
        notifications = mock(ForumNotificationPort.class);
        when(authors.findByIds(any())).thenReturn(Map.of());
        service = new ForumModerationService(boards, topics, replies, audit, authors,
                new JsoupForumContentSanitizer(), growth, notifications);
    }

    // ---------- 审核 ----------

    @Test
    void approvingAPendingTopicPublishesAwardsPointsAndNotifiesTheAuthor() {
        stubTopic("PENDING");
        when(topics.changeStatus(TOPIC_ID, Set.of("PENDING"), "PUBLISHED")).thenReturn(Optional.of("PENDING"));

        service.reviewTopic(TOPIC_ID, ReviewDecision.APPROVE, "内容合规", OPERATOR_ID);

        verify(topics).changeStatus(TOPIC_ID, Set.of("PENDING"), "PUBLISHED");
        verify(growth).fireTask(AUTHOR_ID, ForumGrowthPort.TASK_POST);
        verify(audit).append("TOPIC", TOPIC_ID, OPERATOR_ID, "APPROVE", "内容合规");

        ForumNotification sent = captureNotification();
        assertEquals(AUTHOR_ID, sent.recipientId());
        assertEquals(ForumNotificationPort.TYPE_TOPIC_APPROVED, sent.type());
    }

    @Test
    void rejectingAPendingTopicNotifiesTheAuthorWithTheReasonAndAwardsNothing() {
        stubTopic("PENDING");
        when(topics.changeStatus(TOPIC_ID, Set.of("PENDING"), "REJECTED")).thenReturn(Optional.of("PENDING"));

        service.reviewTopic(TOPIC_ID, ReviewDecision.REJECT, "含广告", OPERATOR_ID);

        verify(audit).append("TOPIC", TOPIC_ID, OPERATOR_ID, "REJECT", "含广告");
        verifyNoInteractions(growth);

        ForumNotification sent = captureNotification();
        assertEquals(ForumNotificationPort.TYPE_TOPIC_REJECTED, sent.type());
        assertEquals("含广告", sent.payload().get("reason"));
    }

    @Test
    void refusesToReviewATopicThatIsNotPending() {
        stubTopic("PUBLISHED");

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.reviewTopic(TOPIC_ID, ReviewDecision.APPROVE, null, OPERATOR_ID));

        assertEquals(400, error.getStatus());
        verify(topics, never()).changeStatus(anyLong(), any(), anyString());
        verifyNoInteractions(audit, notifications);
    }

    // ---------- 隐藏 / 恢复 / 删除 ----------

    @Test
    void hidingOnlyAcceptsPublishedTopics() {
        stubTopic("HIDDEN");
        when(topics.changeStatus(TOPIC_ID, Set.of("PUBLISHED"), "HIDDEN")).thenReturn(Optional.empty());

        assertThrows(BusinessException.class, () -> service.hideTopic(TOPIC_ID, "违规", OPERATOR_ID));
        verifyNoInteractions(audit);
    }

    @Test
    void restoreBringsBackBothHiddenAndRecycledTopics() {
        stubTopic("DELETED");
        when(topics.changeStatus(TOPIC_ID, Set.of("HIDDEN", "DELETED"), "PUBLISHED"))
                .thenReturn(Optional.of("DELETED"));

        service.restoreTopic(TOPIC_ID, OPERATOR_ID);

        verify(topics).changeStatus(TOPIC_ID, Set.of("HIDDEN", "DELETED"), "PUBLISHED");
        verify(audit).append("TOPIC", TOPIC_ID, OPERATOR_ID, "RESTORE", "");
    }

    @Test
    void adminDeleteNeverTouchesAuthorDrafts() {
        stubTopic("PUBLISHED");
        when(topics.changeStatus(eq(TOPIC_ID), any(), eq("DELETED"))).thenReturn(Optional.of("PUBLISHED"));

        service.deleteTopic(TOPIC_ID, "违规", OPERATOR_ID);

        ArgumentCaptor<java.util.Collection<String>> captor = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(topics).changeStatus(eq(TOPIC_ID), captor.capture(), eq("DELETED"));
        assertEquals(false, captor.getValue().contains("DRAFT"), "草稿是作者私有物，管理端删除不应覆盖");
    }

    // ---------- 置顶 / 精华 / 锁定 ----------

    @Test
    void rejectsAnUnknownPinScope() {
        stubTopic("PUBLISHED");
        TopicModeration command = new TopicModeration("EVERYWHERE", null, null);

        assertThrows(BusinessException.class, () -> service.moderateTopic(TOPIC_ID, command, OPERATOR_ID));
        verify(topics, never()).updateModerationFlags(anyLong(), any(), any(), any());
    }

    @Test
    void rejectsAModerationCallThatChangesNothing() {
        stubTopic("PUBLISHED");
        TopicModeration empty = new TopicModeration(null, null, null);

        assertThrows(BusinessException.class, () -> service.moderateTopic(TOPIC_ID, empty, OPERATOR_ID));
    }

    @Test
    void normalizesPinScopeCasingBeforePersisting() {
        stubTopic("PUBLISHED");
        when(topics.updateModerationFlags(TOPIC_ID, "GLOBAL", null, null)).thenReturn(true);

        service.moderateTopic(TOPIC_ID, new TopicModeration(" global ", null, null), OPERATOR_ID);

        verify(topics).updateModerationFlags(TOPIC_ID, "GLOBAL", null, null);
        verify(audit).append(eq("TOPIC"), eq(TOPIC_ID), eq(OPERATOR_ID), eq("MODERATE"), anyString());
    }

    // ---------- 回复 ----------

    @Test
    void adminCannotDeleteAnAcceptedAnswerEither() {
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(
                new ReplyRecord(11L, TOPIC_ID, AUTHOR_ID, null, null, 1, "<p>答</p>", 0, false, Instant.EPOCH, true)));
        when(topics.findByIdForUpdate(TOPIC_ID)).thenReturn(Optional.of(topic("PUBLISHED", 11L)));

        assertThrows(BusinessException.class, () -> service.deleteReply(11L, "违规", OPERATOR_ID));
        verify(replies, never()).softDeleteWithChildren(anyLong());
    }

    // ---------- 列表 ----------

    @Test
    void adminTopicListRejectsAnUnknownStatusFilter() {
        assertThrows(BusinessException.class, () -> service.listTopics("NOPE", null, null, 1, 20));
        verify(topics, never()).pageForAdmin(any(), any(), any(), anyInt(), anyInt());
    }

    // ---------- 版块门槛与分类 ----------

    @Test
    void boardAccessDefaultsAreFilledInAndBadValuesRejected() {
        when(boards.insertBoard(any())).thenReturn(Optional.of(5L));

        service.createBoard(new ManageForumUseCase.BoardUpsert(
                "water", "聊天灌水", "", "", 0, "ACTIVE", null, null, null), OPERATOR_ID);

        ArgumentCaptor<ForumBoardPersistencePort.BoardUpsert> captor =
                ArgumentCaptor.forClass(ForumBoardPersistencePort.BoardUpsert.class);
        verify(boards).insertBoard(captor.capture());
        // 缺省即"公开阅读 + 登录发帖"，与 V28 的列默认值一致
        assertEquals("PUBLIC", captor.getValue().viewAccess());
        assertEquals("SIGNIN", captor.getValue().postAccess());

        assertEquals(400, assertThrows(BusinessException.class, () -> service.createBoard(
                new ManageForumUseCase.BoardUpsert("water", "灌水", "", "", 0, "ACTIVE", null, "SECRET", null),
                OPERATOR_ID)).getStatus());
    }

    @Test
    void boardAccessIsNormalisedToUpperCase() {
        when(boards.insertBoard(any())).thenReturn(Optional.of(5L));

        service.createBoard(new ManageForumUseCase.BoardUpsert(
                "vip-lounge", "会员区", "", "", 0, "ACTIVE", 3L, "vip", "moderator"), OPERATOR_ID);

        ArgumentCaptor<ForumBoardPersistencePort.BoardUpsert> captor =
                ArgumentCaptor.forClass(ForumBoardPersistencePort.BoardUpsert.class);
        verify(boards).insertBoard(captor.capture());
        assertEquals("VIP", captor.getValue().viewAccess());
        assertEquals("MODERATOR", captor.getValue().postAccess());
        assertEquals(3L, captor.getValue().categoryId());
    }

    @Test
    void categorySlugAndNameAreValidatedBeforeInsert() {
        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.createBoardCategory("A_B", "分类", 0, OPERATOR_ID)).getStatus());
        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.createBoardCategory("valid-slug", "   ", 0, OPERATOR_ID)).getStatus());
        verify(boards, never()).insertCategory(anyString(), anyString(), anyInt());
    }

    @Test
    void categoryChangesAreAuditedAndMissingIdsAre404() {
        when(boards.insertCategory("pony-talk", "小马交流", 10)).thenReturn(Optional.of(8L));
        service.createBoardCategory("Pony-Talk", " 小马交流 ", 10, OPERATOR_ID);
        verify(audit).append("CATEGORY", 8L, OPERATOR_ID, "CREATE", "pony-talk 小马交流");

        when(boards.updateCategory(8L, "改名", 10)).thenReturn(false);
        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.updateBoardCategory(8L, "改名", 10, OPERATOR_ID)).getStatus());

        when(boards.deleteCategory(8L)).thenReturn(true);
        service.deleteBoardCategory(8L, OPERATOR_ID);
        verify(audit).append("CATEGORY", 8L, OPERATOR_ID, "DELETE", "");
    }

    // ---------- fixtures ----------

    private ForumNotification captureNotification() {
        ArgumentCaptor<ForumNotification> captor = ArgumentCaptor.forClass(ForumNotification.class);
        verify(notifications).publish(captor.capture());
        return captor.getValue();
    }

    private void stubTopic(String status) {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topic(status, null)));
    }

    private static TopicRecord topic(String status, Long acceptedReplyId) {
        return new TopicRecord(TOPIC_ID, 3L, "chat", "聊天灌水", AUTHOR_ID, "DISCUSSION", acceptedReplyId,
                "标题", "<p>正文</p>", "", status, "PUBLIC", false, "NONE", false,
                0, 0, 0, 0, 0, "PUBLIC", Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, java.util.List.of(), true);
    }

}
