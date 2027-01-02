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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 回复服务：楼中楼只允许一层、回帖通知的收件人计算、删除边界、封禁作者的楼层怎么给人看。 */
class ForumReplyServiceTest {

    private static final long TOPIC_ID = 42L;
    private static final long TOPIC_AUTHOR = 7L;
    private static final long REPLIER = 21L;
    private static final long BANNED = 31L;

    private ForumTopicPersistencePort topics;
    private ForumReplyPersistencePort replies;
    private ForumAuthorDirectoryPort authors;
    private ForumGrowthPort growth;
    private ForumNotificationPort notifications;
    private ForumDiscussionAccess access;
    private ForumReplyService service;

    @Test
    void highlightsOutsideTheCurrentPageKeepTheirReactionAndChildCount() {
        stubTopic("PUBLISHED");
        when(replies.listFloors(eq(TOPIC_ID), isNull(), eq(21), any(), isNull()))
                .thenReturn(List.of(floor(1, REPLIER, 1)));
        when(replies.listHighlighted(TOPIC_ID, 3)).thenReturn(List.of(floor(50, TOPIC_AUTHOR, 50)));
        when(replies.findReactedReplyIds(eq(REPLIER), any())).thenAnswer(invocation -> {
            java.util.Collection<Long> ids = invocation.getArgument(1);
            return ids.contains(50L) ? Set.of(50L) : Set.of();
        });
        when(replies.countChildren(any())).thenReturn(Map.of(50L, 4L));

        var page = service.listReplies(TOPIC_ID, null, 20, null, false, REPLIER);

        var highlighted = page.highlighted().getFirst();
        assertTrue(highlighted.liked());
        assertEquals(4, highlighted.childCount());
        verify(authors).findByIds(Set.of(REPLIER, TOPIC_AUTHOR));
        verify(replies).countChildren(List.of(50L));
    }

    @Test
    void skipsChildCountQueryWhenAllFloorsHaveFewerThanThreeChildren() {
        stubTopic("PUBLISHED");
        ReplyRecord f1 = floor(10, REPLIER, 1);
        ReplyRecord f2 = floor(11, REPLIER, 2);
        ReplyRecord f3 = floor(12, TOPIC_AUTHOR, 3);
        when(replies.listFloors(eq(TOPIC_ID), isNull(), eq(21), any(), isNull()))
                .thenReturn(List.of(f1, f2, f3));
        when(replies.listChildren(List.of(10L, 11L, 12L), 3))
                .thenReturn(List.of(
                        childReply(101L, TOPIC_AUTHOR, 11L, null),
                        childReply(102L, REPLIER, 12L, null),
                        childReply(103L, TOPIC_AUTHOR, 12L, null)
                ));
        when(replies.listHighlighted(TOPIC_ID, 3)).thenReturn(List.of(f3));

        var page = service.listReplies(TOPIC_ID, null, 20, null, false, REPLIER);

        assertEquals(0L, page.items().get(0).childCount());
        assertEquals(1L, page.items().get(1).childCount());
        assertEquals(2L, page.items().get(2).childCount());
        assertEquals(2L, page.highlighted().getFirst().childCount());
        verify(replies, never()).countChildren(any());
        verify(replies, never()).countChildren(any(), any());
    }

    @Test
    void countsOnlyFloorsAtPreviewBoundaryAndOutOfPageHighlights() {
        stubTopic("PUBLISHED");
        ReplyRecord f0 = floor(10, REPLIER, 1);
        ReplyRecord f2 = floor(11, REPLIER, 2);
        ReplyRecord f3More = floor(12, REPLIER, 3);
        ReplyRecord f3Exact = floor(13, REPLIER, 4);
        ReplyRecord outOfPageHighlight = floor(50, TOPIC_AUTHOR, 50);
        when(replies.listFloors(eq(TOPIC_ID), isNull(), eq(21), any(), isNull()))
                .thenReturn(List.of(f0, f2, f3More, f3Exact));
        when(replies.listChildren(List.of(10L, 11L, 12L, 13L), 3))
                .thenReturn(List.of(
                        childReply(201L, TOPIC_AUTHOR, 11L, null),
                        childReply(202L, TOPIC_AUTHOR, 11L, null),
                        childReply(301L, TOPIC_AUTHOR, 12L, null),
                        childReply(302L, TOPIC_AUTHOR, 12L, null),
                        childReply(303L, TOPIC_AUTHOR, 12L, null),
                        childReply(401L, TOPIC_AUTHOR, 13L, null),
                        childReply(402L, TOPIC_AUTHOR, 13L, null),
                        childReply(403L, TOPIC_AUTHOR, 13L, null)
                ));
        when(replies.listHighlighted(TOPIC_ID, 3)).thenReturn(List.of(f2, outOfPageHighlight));
        when(replies.countChildren(List.of(12L, 13L, 50L))).thenReturn(Map.of(12L, 7L, 13L, 3L, 50L, 4L));

        var page = service.listReplies(TOPIC_ID, null, 20, null, false, REPLIER);

        assertEquals(0L, page.items().get(0).childCount());
        assertEquals(2L, page.items().get(1).childCount());
        assertEquals(7L, page.items().get(2).childCount());
        assertEquals(3L, page.items().get(3).childCount());
        assertEquals(2L, page.highlighted().get(0).childCount());
        assertEquals(4L, page.highlighted().get(1).childCount());
        verify(replies).countChildren(List.of(12L, 13L, 50L));
    }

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
        // 默认读得了、不是版主；判权本身见 ForumDiscussionAccessTest
        access = mock(ForumDiscussionAccess.class);
        when(access.requireReadable(any(), any())).thenReturn(new ForumDiscussionAccess.Reader(false));
        service = new ForumReplyService(topics, replies, authors,
                new JsoupForumContentSanitizer(), growth, notifications,
                new ForumMentionNotifier(authors, notifications), sanctions, access);
    }

    // ---------- 嵌套深度 ----------

    @Test
    void refusesToNestBeyondOneLevel() {
        stubTopic("PUBLISHED");
        // 目标父级本身已经是楼中楼（parentReplyId 非空）
        when(replies.findPublishedById(5L)).thenReturn(Optional.of(reply(5L, 9L, 3L)));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.createReply(TOPIC_ID, REPLIER, new CreateReply("<p>hi</p>", 5L, null)));

        assertEquals(400, error.getStatus());
        verify(replies, never()).insertChild(anyLong(), anyLong(), anyLong(), any(), any());
    }

    @Test
    void refusesToReplyToAFloorFromAnotherTopic() {
        stubTopic("PUBLISHED");
        ReplyRecord foreignFloor = new ReplyRecord(5L, TOPIC_ID + 1, 9L, null, null, 1, "<p>x</p>", 0, false, Instant.EPOCH, true);
        when(replies.findPublishedById(5L)).thenReturn(Optional.of(foreignFloor));

        assertThrows(BusinessException.class,
                () -> service.createReply(TOPIC_ID, REPLIER, new CreateReply("<p>hi</p>", 5L, null)));
    }

    // ---------- 可回复状态 ----------

    @Test
    void refusesToReplyToTopicsThatAreNotPublished() {
        for (String status : List.of("DRAFT", "PENDING", "REJECTED", "DELETED")) {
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

        List<ForumNotification> batch = captureSingleBatch();
        assertEquals(1, batch.size());
        ForumNotification sent = batch.getFirst();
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

        List<ForumNotification> batch = captureSingleBatch();
        List<Long> recipients = batch.stream().map(ForumNotification::recipientId).toList();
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

        List<ForumNotification> batch = captureSingleBatch();
        assertEquals(List.of(floorOwner), batch.stream().map(ForumNotification::recipientId).toList());
    }

    @Test
    void batchesNestedReplyReplyToAndMentionsIntoSinglePublishAllWithPriorityDeduplication() {
        stubTopic("PUBLISHED");
        long floorOwner = 30L;
        long replyTo = 31L;
        long mentioned = 33L;
        when(authors.findByIds(any())).thenReturn(Map.of(
                floorOwner, new AuthorSummary(floorOwner, "层主", ""),
                replyTo, new AuthorSummary(replyTo, "被回复者", ""),
                REPLIER, new AuthorSummary(REPLIER, "回复者", ""),
                mentioned, new AuthorSummary(mentioned, "被提及者", "")));
        when(replies.findPublishedById(5L)).thenReturn(Optional.of(reply(5L, floorOwner, null)));
        when(replies.insertChild(eq(TOPIC_ID), eq(5L), eq(REPLIER), eq(replyTo), any()))
                .thenReturn(Optional.of(childReply(12L, REPLIER, 5L, replyTo)));

        service.createReply(TOPIC_ID, REPLIER, new CreateReply(
                "<p><span data-mention=\"30\">@层主</span> <span data-mention=\"31\">@被回复者</span> "
                        + "<span data-mention=\"21\">@自己</span> <span data-mention=\"33\">@被提及者</span></p>",
                5L, replyTo));

        List<ForumNotification> batch = captureSingleBatch();
        assertEquals(List.of(floorOwner, replyTo, mentioned),
                batch.stream().map(ForumNotification::recipientId).toList());
        assertEquals(List.of(
                ForumNotificationPort.TYPE_REPLY_CHILD,
                ForumNotificationPort.TYPE_REPLY_CHILD,
                ForumNotificationPort.TYPE_MENTION),
                batch.stream().map(ForumNotification::type).toList());
        assertEquals(ForumNotificationPort.TYPE_MENTION + ":REPLY:12:" + mentioned, batch.get(2).dedupeKey());
        assertEquals("标题", batch.getFirst().payload().get("topicTitle"));
        assertTrue(batch.getFirst().payload().containsKey("excerpt"));
    }

    @Test
    void skipsPublishAllWhenNestedSelfReplyHasNoExternalRecipients() {
        stubTopic("PUBLISHED");
        when(replies.findPublishedById(5L)).thenReturn(Optional.of(reply(5L, REPLIER, null)));
        when(replies.insertChild(eq(TOPIC_ID), eq(5L), eq(REPLIER), eq(REPLIER), any()))
                .thenReturn(Optional.of(childReply(12L, REPLIER, 5L, REPLIER)));

        service.createReply(TOPIC_ID, REPLIER, new CreateReply("<p>自己补充楼中楼</p>", 5L, REPLIER));

        verifyNoInteractions(notifications);
    }

    @Test
    void treatsALockedTopicAsUnrepliable() {
        stubTopic("PUBLISHED");
        when(replies.insertFloor(eq(TOPIC_ID), eq(REPLIER), any())).thenReturn(Optional.empty());

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.createReply(TOPIC_ID, REPLIER, new CreateReply("<p>沙发</p>", null, null)));
        assertEquals(400, error.getStatus());
    }

    // ---------- 删除 ----------

    @Test
    void refusesToDeleteSomeoneElsesReply() {
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(reply(11L, REPLIER, null)));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.deleteOwnReply(TOPIC_ID, 11L, REPLIER + 1));
        assertEquals(403, error.getStatus());
        verify(replies, never()).softDeleteWithChildren(anyLong());
    }

    @Test
    void refusesToDeleteAnAcceptedAnswer() {
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(reply(11L, REPLIER, null)));
        when(topics.findByIdForUpdate(TOPIC_ID)).thenReturn(Optional.of(topicRecord("PUBLISHED", 11L)));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.deleteOwnReply(TOPIC_ID, 11L, REPLIER));
        assertEquals(400, error.getStatus());
        verify(replies, never()).softDeleteWithChildren(anyLong());
    }

    @Test
    void deletesOwnReplyCascadingToItsChildren() {
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(reply(11L, REPLIER, null)));
        when(topics.findByIdForUpdate(TOPIC_ID)).thenReturn(Optional.of(topicRecord("PUBLISHED", null)));
        when(replies.softDeleteWithChildren(11L)).thenReturn(Optional.of(3));

        service.deleteOwnReply(TOPIC_ID, 11L, REPLIER);

        verify(replies).softDeleteWithChildren(11L);
    }

    // ---------- 点赞 ----------

    @Test
    void togglingAReactionFlipsTheCurrentState() {
        stubTopic("PUBLISHED");
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(reply(11L, REPLIER, null)));
        when(replies.hasReplyReaction(11L, 5L)).thenReturn(false);
        when(replies.addReplyReaction(11L, 5L)).thenReturn(Optional.of(1L));

        var status = service.setReplyReaction(TOPIC_ID, 11L, 5L, true);

        assertTrue(status.active());
        assertEquals(1L, status.count());
        verify(replies, never()).removeReplyReaction(anyLong(), anyLong());
    }

    @Test
    void likingAReplyNotifiesItsAuthorWithADedupeKey() {
        stubTopic("PUBLISHED");
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(reply(11L, REPLIER, null)));
        when(replies.hasReplyReaction(11L, 5L)).thenReturn(false);
        when(replies.addReplyReaction(11L, 5L)).thenReturn(Optional.of(1L));

        service.setReplyReaction(TOPIC_ID, 11L, 5L, true);

        ForumNotification sent = captureSingleNotification();
        assertEquals(REPLIER, sent.recipientId());
        assertEquals(ForumNotificationPort.TYPE_REPLY_LIKE, sent.type());
        assertEquals(ForumNotificationPort.TYPE_REPLY_LIKE + ":11:5", sent.dedupeKey());
    }

    @Test
    void unlikingAReplyOrLikingYourOwnNotifiesNobody() {
        stubTopic("PUBLISHED");
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(reply(11L, REPLIER, null)));

        when(replies.hasReplyReaction(11L, 5L)).thenReturn(true);
        when(replies.removeReplyReaction(11L, 5L)).thenReturn(Optional.of(0L));
        service.setReplyReaction(TOPIC_ID, 11L, 5L, false);

        when(replies.hasReplyReaction(11L, REPLIER)).thenReturn(false);
        when(replies.addReplyReaction(11L, REPLIER)).thenReturn(Optional.of(1L));
        service.setReplyReaction(TOPIC_ID, 11L, REPLIER, true);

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

        List<ForumNotification> batch = captureSingleBatch();
        assertEquals(List.of(TOPIC_AUTHOR, mentioned),
                batch.stream().map(ForumNotification::recipientId).toList());
        assertEquals(List.of(ForumNotificationPort.TYPE_REPLY, ForumNotificationPort.TYPE_MENTION),
                batch.stream().map(ForumNotification::type).toList());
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

        List<ForumNotification> batch = captureSingleBatch();
        assertEquals(List.of(TOPIC_AUTHOR), batch.stream().map(ForumNotification::recipientId).toList());
        assertEquals(ForumNotificationPort.TYPE_REPLY, batch.getFirst().type());
    }

    // ---------- 封禁作者的楼层 ----------

    /** 楼层照留、楼号不变，别人看到的是屏蔽提示；同一页里别人的楼层不受影响。 */
    @Test
    void masksABannedAuthorsFloorButKeepsItsPlace() {
        stubTopic("PUBLISHED");
        when(replies.listFloors(eq(TOPIC_ID), isNull(), org.mockito.ArgumentMatchers.anyInt(), any(), isNull()))
                .thenReturn(List.of(bannedReply(11L, 1), floor(12L, REPLIER, 2)));

        var page = service.listReplies(TOPIC_ID, null, 20, null, false, 5L);

        var masked = page.items().getFirst();
        assertEquals(1, masked.floorNo());
        assertTrue(masked.authorBanned());
        assertTrue(masked.contentMasked());
        assertEquals("", masked.contentHtml());
        var kept = page.items().get(1);
        assertEquals(false, kept.contentMasked());
        assertEquals("<p>内容</p>", kept.contentHtml());
    }

    /** 版主要据此处理：原文照常给他，同时标出作者已被封禁。 */
    @Test
    void boardModeratorsStillReadABannedAuthorsFloor() {
        stubTopic("PUBLISHED");
        when(access.requireReadable(any(), any())).thenReturn(new ForumDiscussionAccess.Reader(true));
        when(replies.listFloors(eq(TOPIC_ID), isNull(), org.mockito.ArgumentMatchers.anyInt(), any(), isNull()))
                .thenReturn(List.of(bannedReply(11L, 1)));

        var reply = service.listReplies(TOPIC_ID, null, 20, null, false, 5L).items().getFirst();

        assertTrue(reply.authorBanned());
        assertEquals(false, reply.contentMasked());
        assertEquals("<p>封禁前写的</p>", reply.contentHtml());
    }

    /** 被屏蔽的楼层不能再点赞；取消已有的赞不受影响。 */
    @Test
    void refusesToLikeABannedAuthorsFloorButLetsAnExistingLikeGo() {
        stubTopic("PUBLISHED");
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(bannedReply(11L, 1)));

        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.setReplyReaction(TOPIC_ID, 11L, 5L, true)).getStatus());
        verify(replies, never()).addReplyReaction(anyLong(), anyLong());

        when(replies.hasReplyReaction(11L, 5L)).thenReturn(true);
        when(replies.removeReplyReaction(11L, 5L)).thenReturn(Optional.of(0L));
        assertEquals(false, service.setReplyReaction(TOPIC_ID, 11L, 5L, false).active());
    }

    @Test
    void listingRepliesNeverExposesDeletedTopics() {
        stubTopic("DELETED");

        assertThrows(BusinessException.class,
                () -> service.listReplies(TOPIC_ID, null, 20, null, false, null));
        verify(replies, never()).listFloors(anyLong(), isNull(), org.mockito.ArgumentMatchers.anyInt(), any(), isNull());
    }

    // ---------- 编辑 ----------

    @Test
    void editsOwnReplySanitizingHtmlAndReturningEditedAt() {
        stubTopic("PUBLISHED");
        Instant editedAt = Instant.parse("2026-06-01T10:00:00Z");
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(floor(11L, REPLIER, 2)));
        when(replies.updateContent(TOPIC_ID, 11L, "<p>修订内容</p>"))
                .thenReturn(Optional.of(new ReplyRecord(
                        11L, TOPIC_ID, REPLIER, null, null, 2, "<p>修订内容</p>",
                        3L, false, Instant.EPOCH, true, editedAt)));
        when(replies.findReactedReplyIds(eq(REPLIER), any())).thenReturn(Set.of(11L));
        when(replies.countChildren(List.of(11L))).thenReturn(Map.of(11L, 2L));

        var updated = service.editOwnReply(TOPIC_ID, 11L, REPLIER, "<p>修订内容</p><script>alert(1)</script>");

        assertEquals("<p>修订内容</p>", updated.contentHtml());
        assertEquals(editedAt, updated.editedAt());
        assertTrue(updated.liked());
        assertEquals(2L, updated.childCount());
    }

    @Test
    void refusesToEditSomeoneElsesDeletedOrBannedReply() {
        stubTopic("PUBLISHED");
        when(replies.findPublishedById(11L)).thenReturn(Optional.of(floor(11L, REPLIER, 2)));
        BusinessException nonOwner = assertThrows(BusinessException.class,
                () -> service.editOwnReply(TOPIC_ID, 11L, REPLIER + 1, "<p>改</p>"));
        assertEquals(403, nonOwner.getStatus());

        when(replies.findPublishedById(12L)).thenReturn(Optional.empty());
        BusinessException deleted = assertThrows(BusinessException.class,
                () -> service.editOwnReply(TOPIC_ID, 12L, REPLIER, "<p>改</p>"));
        assertEquals(404, deleted.getStatus());

        when(replies.findPublishedById(13L)).thenReturn(Optional.of(bannedReply(13L, 3)));
        BusinessException banned = assertThrows(BusinessException.class,
                () -> service.editOwnReply(TOPIC_ID, 13L, BANNED, "<p>改</p>"));
        assertEquals(403, banned.getStatus());

        BusinessException empty = assertThrows(BusinessException.class,
                () -> service.editOwnReply(TOPIC_ID, 11L, REPLIER, "<script>alert(1)</script>"));
        assertEquals(400, empty.getStatus());

        verify(replies, never()).updateContent(anyLong(), anyLong(), any());
    }

    // ---------- fixtures ----------

    private ForumNotification captureSingleNotification() {
        ArgumentCaptor<ForumNotification> captor = ArgumentCaptor.forClass(ForumNotification.class);
        verify(notifications).publish(captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings("unchecked")
    private List<ForumNotification> captureSingleBatch() {
        ArgumentCaptor<List<ForumNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notifications, times(1)).publishAll(captor.capture());
        verify(notifications, never()).publish(any());
        return captor.getValue();
    }

    private void stubTopic(String status) {
        when(topics.findById(TOPIC_ID)).thenReturn(Optional.of(topicRecord(status, null)));
        when(topics.findByIdForUpdate(TOPIC_ID)).thenReturn(Optional.of(topicRecord(status, null)));
    }

    private static TopicRecord topicRecord(String status, Long acceptedReplyId) {
        return new TopicRecord(TOPIC_ID, 3L, "chat", "聊天灌水", TOPIC_AUTHOR, "DISCUSSION", acceptedReplyId,
                "标题", "<p>正文</p>", "", status, "PUBLIC", false, "NONE", false,
                0, 0, 0, 0, 0, "PUBLIC", Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, List.of(), true);
    }

    private static ReplyRecord reply(long id, long authorId, Long parentReplyId) {
        return new ReplyRecord(id, TOPIC_ID, authorId, parentReplyId, null, 1, "<p>内容</p>", 0, false, Instant.EPOCH, true);
    }

    private static ReplyRecord floor(long id, long authorId, int floorNo) {
        return new ReplyRecord(id, TOPIC_ID, authorId, null, null, floorNo, "<p>内容</p>", 0, false, Instant.EPOCH, true);
    }

    /** 作者账号已被封禁的主楼 */
    private static ReplyRecord bannedReply(long id, int floorNo) {
        return new ReplyRecord(id, TOPIC_ID, BANNED, null, null, floorNo, "<p>封禁前写的</p>", 0, false, Instant.EPOCH, false);
    }

    private static ReplyRecord childReply(long id, long authorId, Long parentReplyId, Long replyToUserId) {
        return new ReplyRecord(id, TOPIC_ID, authorId, parentReplyId, replyToUserId, null,
                "<p>内容</p>", 0, false, Instant.EPOCH, true);
    }
}
