package com.eypasoft.euframe.engagement.interaction.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.engagement.api.ModerateCommentsUseCase;
import com.eypasoft.euframe.engagement.api.ModerateCommentsUseCase.Status;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentAuthorDirectoryPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentModerationPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentModerationPort.CommentRow;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentNotificationPort;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 删除要写原因、删过的不再删、作者收到不署名的系统通知（老站游客不发）；列表按作者、删除人补上名字。 */
class CommentModerationServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-27T00:00:00Z");

    private final CommentModerationPort comments = mock(CommentModerationPort.class);
    private final CommentAuthorDirectoryPort authors = mock(CommentAuthorDirectoryPort.class);
    private final CommentNotificationPort notifications = mock(CommentNotificationPort.class);
    private final CommentModerationService service = new CommentModerationService(comments, authors, notifications);

    @Test
    void deletesWithAReasonAndTellsTheAuthorWithoutNamingTheModerator() {
        when(comments.findById(5L)).thenReturn(Optional.of(row(5L, 9L, null, Status.VISIBLE, "这是一条违规的评论")));
        when(comments.deleteThread(5L, 7L, "人身攻击")).thenReturn(new CommentModerationPort.DeletedThread(3, 2));

        var deletion = service.delete(5L, "  人身攻击  ", 7L);

        assertEquals(new ModerateCommentsUseCase.Deletion(11L, 3), deletion);
        var sent = ArgumentCaptor.forClass(CommentNotificationPort.CommentNotification.class);
        verify(notifications).publish(sent.capture());
        assertEquals(9L, sent.getValue().recipientId());
        assertEquals("COMMENT_DELETED", sent.getValue().type());
        assertNull(sent.getValue().actorId());
        assertEquals("人身攻击", sent.getValue().payload().get("reason"));
        assertEquals("小马的故事", sent.getValue().payload().get("title"));
    }

    @Test
    void refusesWithoutAReasonAndDoesNotDeleteTwice() {
        assertThrows(BusinessException.class, () -> service.delete(5L, " ", 7L));

        when(comments.findById(5L)).thenReturn(Optional.of(row(5L, 9L, null, Status.DELETED, "早就删了")));
        assertEquals(409, assertThrows(BusinessException.class, () -> service.delete(5L, "违规", 7L)).getStatus());

        // 另一位审核员抢先删掉了：这次什么也没删到
        when(comments.findById(6L)).thenReturn(Optional.of(row(6L, 9L, null, Status.VISIBLE, "评论")));
        when(comments.deleteThread(6L, 7L, "违规")).thenReturn(new CommentModerationPort.DeletedThread(0, 0));
        assertEquals(409, assertThrows(BusinessException.class, () -> service.delete(6L, "违规", 7L)).getStatus());
        verify(notifications, never()).publish(any());
    }

    @Test
    void doesNotNotifyTheLegacyGuestPlaceholderAccount() {
        when(comments.findById(5L)).thenReturn(Optional.of(row(5L, 9L, "老站游客", Status.VISIBLE, "游客留言")));
        when(comments.deleteThread(anyLong(), anyLong(), anyString())).thenReturn(new CommentModerationPort.DeletedThread(1, 1));

        service.delete(5L, "广告", 7L);

        verify(notifications, never()).publish(any());
    }

    @Test
    void listsWithAuthorAndModeratorNamesAndNormalizedFilters() {
        CommentRow deleted = new CommentRow(5L, 11L, "小马的故事", "LITERATURE", 9L, null, null, 0, "评论", Status.DELETED,
                0, NOW, 7L, NOW, "违规");
        CommentRow guest = row(6L, 3L, "老站游客", Status.DELETED, "游客留言");
        var normalized = new ModerateCommentsUseCase.Query("关键词", null, null, Status.DELETED);
        when(comments.find(normalized, 0, 20)).thenReturn(List.of(deleted, guest));
        when(comments.count(normalized)).thenReturn(2L);
        when(authors.findByIds(any())).thenReturn(Map.of(
                9L, new AuthorSummary(9L, "作者甲", "/a.png"), 7L, new AuthorSummary(7L, "审核员乙", "")));

        var page = service.list(new ModerateCommentsUseCase.Query("  关键词 ", -1L, 0L, Status.DELETED), new PageWindow(0, 20));

        assertEquals(2L, page.totalElements());
        assertEquals("作者甲", page.content().get(0).authorName());
        assertEquals("审核员乙", page.content().get(0).deletedByName());
        assertNull(page.content().get(0).replyContext());
        assertEquals("老站游客", page.content().get(1).authorName());
        assertFalse(page.content().get(0).legacyGuest());
        assertTrue(page.content().get(1).legacyGuest());
    }

    @Test
    void resolvesParentFloorAndDistinctReplyTargetForSecondLevelReplies() {
        CommentRow directReply = new CommentRow(
                20L, 11L, "小马的故事", "LITERATURE", 9L, null, 10L,
                new CommentModerationPort.ReplyTarget(8L, null, 8L, null, "怎么存档\r\n啊啊啊", Status.VISIBLE),
                0, "按 F5 保存", Status.VISIBLE, 1, NOW, null, null, null);
        CommentRow subReply = new CommentRow(
                21L, 11L, "小马的故事", "LITERATURE", 12L, null, 10L,
                new CommentModerationPort.ReplyTarget(9L, null, 8L, null, "怎么存档", Status.DELETED),
                0, "谢谢解答", Status.VISIBLE, 0, NOW, null, null, null);
        var query = new ModerateCommentsUseCase.Query(null, null, null, Status.VISIBLE);
        when(comments.find(query, 0, 20)).thenReturn(List.of(directReply, subReply));
        when(comments.count(query)).thenReturn(2L);
        when(authors.findByIds(any())).thenReturn(Map.of(
                8L, new AuthorSummary(8L, "层主甲", ""),
                9L, new AuthorSummary(9L, "热心人乙", ""),
                12L, new AuthorSummary(12L, "读者丙", "")));

        var page = service.list(query, new PageWindow(0, 20));

        var firstContext = page.content().get(0).replyContext();
        assertEquals(new ModerateCommentsUseCase.ReplyContext(10L, "层主甲", "怎么存档 啊啊啊", false, null), firstContext);
        var secondContext = page.content().get(1).replyContext();
        assertEquals(new ModerateCommentsUseCase.ReplyContext(10L, "层主甲", "怎么存档", true, "热心人乙"), secondContext);
    }

    @Test
    void approvesPendingCommentAndDispatchesDeferredMentionNotifications() {
        var signaled = new java.util.ArrayList<Long>();
        var moderationService = new CommentModerationService(comments, authors, notifications, signaled::add);
        when(comments.approvePending(55L)).thenReturn(new CommentModerationPort.ApprovedComment(
                55L, 11L, "小马的故事", "LITERATURE", 9L, "@热心人乙 来看看", List.of(12L)));
        when(authors.findByIds(any())).thenReturn(Map.of(
                9L, new AuthorSummary(9L, "作者甲", ""),
                12L, new AuthorSummary(12L, "热心人乙", "")));

        var approval = moderationService.approve(55L, 7L);

        assertEquals(new ModerateCommentsUseCase.Approval(11L, 55L), approval);
        assertEquals(List.of(9L), signaled);
        var sent = ArgumentCaptor.forClass(CommentNotificationPort.CommentNotification.class);
        verify(notifications).publish(sent.capture());
        assertEquals(12L, sent.getValue().recipientId());
        assertEquals("ARTICLE_COMMENT_MENTION", sent.getValue().type());
        assertEquals("作者甲", sent.getValue().payload().get("actorName"));
    }

    private static CommentRow row(long id, long userId, String guestName, Status status, String content) {
        return new CommentRow(id, 11L, "小马的故事", "LITERATURE", userId, guestName, null, 2, content, status, 0, NOW,
                null, null, null);
    }
}
