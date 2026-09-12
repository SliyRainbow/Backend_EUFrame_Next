package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.model.AuthorSummary;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase.CreateReply;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort.ForumNotification;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort.ReplyRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 回复服务：楼中楼只允许一层、回帖通知的收件人计算、删除边界。 */
class ForumReplyServiceTest {

    private static final long TOPIC_ID = 42L;
    private static final long TOPIC_AUTHOR = 7L;
    private static final long REPLIER = 21L;

    private ForumTopicPersistencePort topics;
    private ForumReplyPersistencePort replies;
    private ForumAuthorDirectoryPort authors;
    private ForumGrowthPort growth;
    private ForumNotificationPort notifications;
    private ForumReplyService service;

    @BeforeEach
    void setUp() {
        topics = mock(ForumTopicPersistencePort.class);
        replies = mock(ForumReplyPersistencePort.class);
        authors = mock(ForumAuthorDirectoryPort.class);
        growth = mock(ForumGrowthPort.class);
        notifications = mock(ForumNotificationPort.class);
        when(authors.findByIds(any())).thenReturn(Map.of());
        // 未被禁言：SpeechGuard 拿到 empty 即放行
        UserSanctionQuery sanctions = mock(UserSanctionQuery.class);
        when(sanctions.findActiveMute(anyLong())).thenReturn(Optional.empty());
        service = new ForumReplyService(topics, replies, authors,
                new JsoupForumContentSanitizer(), growth, notifications,
                new ForumMentionNotifier(authors, notifications), sanctions);
    }

    // ---------- 嵌套深度 ----------

    @Test
    void refusesToNestBeyondOneLevel() {
        stubTopic("PUBLISHED");
        // 目标父级本身已经是楼中楼（parentReplyId 非空）
        when(replies.findPublishedById(5L)).thenReturn(Optional.of(reply(5L, 9L, 3L)));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.createReply(TOPIC_ID, REPLIER, new CreateReply("<p>hi</p>", 5L, null)));

        assertEquals(400, error.getCode());
        verify(replies, never()).insertChild(anyLong(), anyLong(), anyLong(), any(), any());
    }

    @Test
    void refusesToReplyToAFloorFromAnotherTopic() {
        stubTopic("PUBLISHED");
        ReplyRecord foreignFloor = new ReplyRecord(5L, TOPIC_ID + 1, 9L, null, null, 1, "<p>x</p>", 0, false, Instant.EPOCH);
        when(replies.findPublishedById(5L)).thenReturn(Optional.of(foreignFloor));

        assertThrows(BusinessException.class,
                () -> service.createReply(TOPIC_ID, REPLIER, new CreateReply("<p>hi</p>", 5L, null)));
    }

    // ---------- 可回复状态 ----------

    @Test
    void refusesToReplyToTopicsThatAreNotPublished() {
        for (String status : List.of("DRAFT", "PENDING", "HIDDEN", "DELETED")) {
            stubTopic(status);
            assertThrows(BusinessException.class,
                    () -> service.createReply(TOPIC_ID, REPLIER, new CreateReply("<p>hi</p>", null, null)),
                    status + " 帖子不应可回复");
        }
        verify(replies, never()).insertFloor(anyLong(), anyLong(), any());
    }

    @Test
    void rejectsRepliesThatAreEmptyOnceSanitized() {
        stubTopic("PUBLISHED");

        assertThrows(BusinessException.class,
                () -> service.createReply(TOPIC_ID, REPLIER, new CreateReply("<script>alert(1)</script>", null, null)));
        verifyNoInteractions(growth);
    }

    // ---------- 通知收件人 ----------

    @Test
    void notifiesTheTopicAuthorWhenSomeoneAddsAFloor() {
        stubTopic("PUBLISHED");
        when(replies.insertFloor(eq(TOPIC_ID), eq(REPLIER), any()))
                .thenReturn(Optional.of(reply(11L, REPLIER, null)));

        service.createReply(TOPIC_ID, REPLIER, new CreateReply("<p>沙发</p>", null, null));

        ForumNotification sent = captureSingleNotification();
        assertEquals(TOPIC_AUTHOR, sent.recipientId());
        assertEquals(ForumNotificationPort.TYPE_REPLY, sent.type());
        assertEquals(REPLIER, sent.actorId());
        assertTrue(sent.payload().containsKey("excerpt"), "通知带展示快照，读侧不回查论坛");
        verify(growth).fireTask(REPLIER, ForumGrowthPort.TASK_REPLY);
    }

    @Test
    void doesNotNotifyAuthorsRepliyingToThemselves() {
        stubTopic("PUBLISHED");
        when(replies.insertFloor(eq(TOPIC_ID), eq(TOPIC_AUTHOR), any()))
                .thenReturn(Optional.of(reply(11L, TOPIC_AUTHOR, null)));

        service.createReply(TOPIC_ID, TOPIC_AUTHOR, new CreateReply("<p>自己补充</p>", null, null));

        verifyNoInteractions(notifications);
    }

    @Test
    void notifiesBothTheFloorOwnerAndTheMentionedUserExactlyOnce() {
        stubTopic("PUBLISHED");
        long floorOwner = 30L;
        long mentioned = 31L;
        when(replies.findPublishedById(5L)).thenReturn(Optional.of(reply(5L, floorOwner, null)));
        when(replies.insertChild(eq(TOPIC_ID), eq(5L), eq(REPLIER), eq(mentioned), any()))
                .thenReturn(Optional.of(childReply(12L, REPLIER, 5L, mentioned)));

        service.createReply(TOPIC_ID, REPLIER, new CreateReply("<p>回复</p>", 5L, mentioned));

        ArgumentCaptor<ForumNotification> captor = ArgumentCaptor.forClass(ForumNotification.class);
        verify(notifications, org.mockito.Mockito.times(2)).publish(captor.capture());
        List<Long> recipients = captor.getAllValues().stream().map(ForumNotification::recipientId).toList();
        assertEquals(List.of(floorOwner, mentioned), recipients);
    }

    @Test
    void deduplicatesWhenTheFloorOwnerIsAlsoTheMentionedUser() {
        stubTopic("PUBLISHED");
        long floorOwner = 30L;
        when(replies.findPublishedById(5L)).thenReturn(Optional.of(reply(5L, floorOwner, null)));
        when(replies.insertChild(eq(TOPIC_ID), eq(5L), eq(REPLIER), eq(floorOwner), any()))
                .thenReturn(Optional.of(childReply(12L, REPLIER, 5L, floorOwner)));

        service.createReply(TOPIC_ID, REPLIER, new CreateReply("<p>回复</p>", 5L, floorOwner));

        verify(notifications, org.mockito.Mockito.times(1)).publish(any());
    }

    @Test
    void treatsALockedTopicAsUnrepliable() {
        stubTopic("PUBLISHED");
        when(replies.insertFloor(eq(TOPIC_ID), eq(REPLIER), any())).thenReturn(Optional.empty());

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.createReply(TOPIC_ID, REPLIER, new CreateReply("<p>沙发</p>", null, null)));
        assertEquals(400, error.getCode());
    }

    // ---------- 删除 ----------

    @Test
    void refusesToDeleteSomeoneElsesReply() {
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(reply(11L, REPLIER, null)));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.deleteOwnReply(TOPIC_ID, 11L, REPLIER + 1));
        assertEquals(403, error.getCode());
        verify(replies, never()).softDeleteWithChildren(anyLong());
    }

    @Test
    void refusesToDeleteAnAcceptedAnswer() {
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(reply(11L, REPLIER, null)));
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topicRecord("PUBLISHED", 11L)));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.deleteOwnReply(TOPIC_ID, 11L, REPLIER));
        assertEquals(400, error.getCode());
        verify(replies, never()).softDeleteWithChildren(anyLong());
    }

    @Test
    void deletesOwnReplyCascadingToItsChildren() {
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(reply(11L, REPLIER, null)));
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topicRecord("PUBLISHED", null)));
        when(replies.softDeleteWithChildren(11L)).thenReturn(Optional.of(3));

        service.deleteOwnReply(TOPIC_ID, 11L, REPLIER);

        verify(replies).softDeleteWithChildren(11L);
    }

    // ---------- 点赞 ----------

    @Test
    void togglingAReactionFlipsTheCurrentState() {
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(reply(11L, REPLIER, null)));
        when(replies.hasReplyReaction(11L, 5L)).thenReturn(false);
        when(replies.addReplyReaction(11L, 5L)).thenReturn(Optional.of(1L));

        var status = service.toggleReplyReaction(TOPIC_ID, 11L, 5L);

        assertTrue(status.active());
        assertEquals(1L, status.count());
        verify(replies, never()).removeReplyReaction(anyLong(), anyLong());
    }

    @Test
    void likingAReplyNotifiesItsAuthorWithADedupeKey() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topicRecord("PUBLISHED", null)));
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(reply(11L, REPLIER, null)));
        when(replies.hasReplyReaction(11L, 5L)).thenReturn(false);
        when(replies.addReplyReaction(11L, 5L)).thenReturn(Optional.of(1L));

        service.toggleReplyReaction(TOPIC_ID, 11L, 5L);

        ForumNotification sent = captureSingleNotification();
        assertEquals(REPLIER, sent.recipientId());
        assertEquals(ForumNotificationPort.TYPE_REPLY_LIKE, sent.type());
        assertEquals(ForumNotificationPort.TYPE_REPLY_LIKE + ":11:5", sent.dedupeKey());
    }

    @Test
    void unlikingAReplyOrLikingYourOwnNotifiesNobody() {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topicRecord("PUBLISHED", null)));
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(reply(11L, REPLIER, null)));

        when(replies.hasReplyReaction(11L, 5L)).thenReturn(true);
        when(replies.removeReplyReaction(11L, 5L)).thenReturn(Optional.of(0L));
        service.toggleReplyReaction(TOPIC_ID, 11L, 5L);

        when(replies.hasReplyReaction(11L, REPLIER)).thenReturn(false);
        when(replies.addReplyReaction(11L, REPLIER)).thenReturn(Optional.of(1L));
        service.toggleReplyReaction(TOPIC_ID, 11L, REPLIER);

        verifyNoInteractions(notifications);
    }

    @Test
    void mentionsInAReplyNotifyPeopleTheReplyRulesMissed() {
        stubTopic("PUBLISHED");
        long mentioned = 33L;
        when(authors.findByIds(any())).thenReturn(Map.of(
                mentioned, new AuthorSummary(mentioned, "被提及的人", "")));
        when(replies.insertFloor(eq(TOPIC_ID), eq(REPLIER), any()))
                .thenReturn(Optional.of(reply(11L, REPLIER, null)));

        service.createReply(TOPIC_ID, REPLIER,
                new CreateReply("<p>问问 <span data-mention=\"33\">@某人</span></p>", null, null));

        ArgumentCaptor<ForumNotification> captor = ArgumentCaptor.forClass(ForumNotification.class);
        verify(notifications, org.mockito.Mockito.times(2)).publish(captor.capture());
        // 第一条给楼主（回帖通知），第二条给被 @ 的人
        assertEquals(List.of(TOPIC_AUTHOR, mentioned),
                captor.getAllValues().stream().map(ForumNotification::recipientId).toList());
        assertEquals(ForumNotificationPort.TYPE_MENTION, captor.getAllValues().getLast().type());
    }

    @Test
    void doesNotSendAMentionToSomeoneAlreadyGettingTheReplyNotification() {
        stubTopic("PUBLISHED");
        when(authors.findByIds(any())).thenReturn(Map.of(
                TOPIC_AUTHOR, new AuthorSummary(TOPIC_AUTHOR, "楼主", "")));
        when(replies.insertFloor(eq(TOPIC_ID), eq(REPLIER), any()))
                .thenReturn(Optional.of(reply(11L, REPLIER, null)));

        service.createReply(TOPIC_ID, REPLIER,
                new CreateReply("<p><span data-mention=\"7\">@楼主</span> 你看</p>", null, null));

        verify(notifications, org.mockito.Mockito.times(1)).publish(any());
    }

    @Test
    void listingRepliesNeverExposesDeletedTopics() {
        stubTopic("DELETED");

        assertThrows(BusinessException.class,
                () -> service.listReplies(TOPIC_ID, null, 20, null, false, null));
        verify(replies, never()).listFloors(anyLong(), isNull(), org.mockito.ArgumentMatchers.anyInt(), any(), isNull());
    }

    // ---------- fixtures ----------

    private ForumNotification captureSingleNotification() {
        ArgumentCaptor<ForumNotification> captor = ArgumentCaptor.forClass(ForumNotification.class);
        verify(notifications).publish(captor.capture());
        return captor.getValue();
    }

    private void stubTopic(String status) {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topicRecord(status, null)));
    }

    private static TopicRecord topicRecord(String status, Long acceptedReplyId) {
        return new TopicRecord(TOPIC_ID, 3L, "chat", "聊天灌水", TOPIC_AUTHOR, "DISCUSSION", acceptedReplyId,
                "标题", "<p>正文</p>", "", status, "PUBLIC", false, "NONE", false,
                0, 0, 0, 0, 0, "PUBLIC", Instant.EPOCH, Instant.EPOCH);
    }

    private static ReplyRecord reply(long id, long authorId, Long parentReplyId) {
        return new ReplyRecord(id, TOPIC_ID, authorId, parentReplyId, null, 1, "<p>内容</p>", 0, false, Instant.EPOCH);
    }

    private static ReplyRecord childReply(long id, long authorId, Long parentReplyId, Long replyToUserId) {
        return new ReplyRecord(id, TOPIC_ID, authorId, parentReplyId, replyToUserId, null,
                "<p>内容</p>", 0, false, Instant.EPOCH);
    }
}
