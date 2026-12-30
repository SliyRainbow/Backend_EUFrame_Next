package com.eypasoft.euframe.engagement.interaction.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.engagement.interaction.adapter.out.sanitization.JsoupCommentSanitizer;
import com.eypasoft.euframe.engagement.interaction.application.port.out.ArticleInteractionAccessPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentAuthorDirectoryPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentNotificationPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentViewerPolicy;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort.ArticleSummary;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort.CommentRecord;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort.CommentState;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 作品评论置顶与本人编辑的权限、状态与富文本净化契约。 */
class ArticleCommentPinAndEditTest {
    private static final long ARTICLE_ID = 55L;
    private static final long AUTHOR_ID = 10L;
    private static final long COMMENTER_ID = 20L;
    private static final long OTHER_USER_ID = 30L;
    private static final long COMMENT_ID = 100L;

    private InteractionPersistencePort persistence;
    private ArticleInteractionService service;

    @BeforeEach
    void setUp() {
        persistence = mock(InteractionPersistencePort.class);
        ArticleInteractionAccessPort access = mock(ArticleInteractionAccessPort.class);
        CommentAuthorDirectoryPort authors = mock(CommentAuthorDirectoryPort.class);
        CommentNotificationPort notifications = mock(CommentNotificationPort.class);
        UserSanctionQuery sanctions = mock(UserSanctionQuery.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);

        when(access.canInteract(eq(ARTICLE_ID), any())).thenReturn(true);
        when(sanctions.findActiveMute(anyLong())).thenReturn(Optional.empty());
        when(authors.findByIds(any())).thenReturn(Map.of(
                AUTHOR_ID, new AuthorSummary(AUTHOR_ID, "作者", "", 3),
                COMMENTER_ID, new AuthorSummary(COMMENTER_ID, "评论者", "", 2)
        ));
        when(persistence.findArticleSummary(ARTICLE_ID))
                .thenReturn(Optional.of(new ArticleSummary(ARTICLE_ID, AUTHOR_ID, "测试作品", "LITERATURE")));

        service = new ArticleInteractionService(
                persistence, access, authors, notifications, userId -> { },
                new JsoupCommentSanitizer(), sanctions, settings, mock(CommentViewerPolicy.class)
        );
    }

    @Test
    void creatorCanPinAndUnpinRootComment() {
        when(persistence.findCommentState(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentState(COMMENT_ID, COMMENTER_ID, null, "VISIBLE", true, null)));
        when(persistence.pinComment(ARTICLE_ID, COMMENT_ID, AUTHOR_ID))
                .thenReturn(Optional.of(new CommentRecord(
                        COMMENT_ID, COMMENTER_ID, null, "好文", "<p>好文</p>", Instant.EPOCH,
                        5L, false, List.of(), List.of(), true, null, null, 0L, true, null
                )));
        when(persistence.unpinComment(ARTICLE_ID, COMMENT_ID, AUTHOR_ID))
                .thenReturn(Optional.of(new CommentRecord(
                        COMMENT_ID, COMMENTER_ID, null, "好文", "<p>好文</p>", Instant.EPOCH,
                        5L, false, List.of(), List.of(), true, null, null, 0L, false, null
                )));

        var pinned = service.pinComment(ARTICLE_ID, COMMENT_ID, AUTHOR_ID);
        assertTrue(pinned.pinned());
        assertEquals(5L, pinned.likes());

        var unpinned = service.unpinComment(ARTICLE_ID, COMMENT_ID, AUTHOR_ID);
        assertFalse(unpinned.pinned());
    }

    @Test
    void rejectsPinAndUnpinFromNonArticleAuthorWith403() {
        BusinessException pinError = assertThrows(BusinessException.class,
                () -> service.pinComment(ARTICLE_ID, COMMENT_ID, OTHER_USER_ID));
        assertEquals(403, pinError.getStatus());

        BusinessException unpinError = assertThrows(BusinessException.class,
                () -> service.unpinComment(ARTICLE_ID, COMMENT_ID, OTHER_USER_ID));
        assertEquals(403, unpinError.getStatus());

        verify(persistence, never()).pinComment(anyLong(), anyLong(), anyLong());
        verify(persistence, never()).unpinComment(anyLong(), anyLong(), anyLong());
    }

    @Test
    void rejectsPinningChildReplyPendingOrDeletedComment() {
        when(persistence.findCommentState(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentState(COMMENT_ID, COMMENTER_ID, 99L, "VISIBLE", true, null)));
        BusinessException childError = assertThrows(BusinessException.class,
                () -> service.pinComment(ARTICLE_ID, COMMENT_ID, AUTHOR_ID));
        assertEquals(400, childError.getStatus());

        when(persistence.findCommentState(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentState(COMMENT_ID, COMMENTER_ID, null, "PENDING", true, null)));
        BusinessException pendingError = assertThrows(BusinessException.class,
                () -> service.pinComment(ARTICLE_ID, COMMENT_ID, AUTHOR_ID));
        assertEquals(400, pendingError.getStatus());

        when(persistence.findCommentState(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentState(COMMENT_ID, COMMENTER_ID, null, "DELETED", true, null)));
        BusinessException deletedError = assertThrows(BusinessException.class,
                () -> service.pinComment(ARTICLE_ID, COMMENT_ID, AUTHOR_ID));
        assertEquals(404, deletedError.getStatus());

        verify(persistence, never()).pinComment(anyLong(), anyLong(), anyLong());
    }

    @Test
    void editsOwnCommentSanitizingHtmlAndReturningEditedAt() {
        Instant editedAt = Instant.parse("2026-06-01T12:00:00Z");
        when(persistence.findCommentState(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentState(COMMENT_ID, COMMENTER_ID, null, "VISIBLE", true, null)));
        when(persistence.updateOwnComment(eq(ARTICLE_ID), eq(COMMENT_ID), eq(COMMENTER_ID),
                eq("修正后的内容"), eq("<p>修正后的内容</p>")))
                .thenReturn(Optional.of(new CommentRecord(
                        COMMENT_ID, COMMENTER_ID, null, "修正后的内容", "<p>修正后的内容</p>", Instant.EPOCH,
                        7L, true, List.of(), List.of(), true, null, null, 2L, true, editedAt
                )));

        var updated = service.editOwnComment(
                ARTICLE_ID, COMMENT_ID, COMMENTER_ID, "<p>修正后的内容</p><script>alert(1)</script>");

        assertEquals("修正后的内容", updated.content());
        assertEquals("<p>修正后的内容</p>", updated.contentHtml());
        assertEquals(editedAt, updated.editedAt());
        assertNotNull(updated.editedAt());
        assertEquals(7L, updated.likes());
        assertEquals(2L, updated.childCount());
        assertTrue(updated.pinned());
    }

    @Test
    void rejectsEditingOthersDeletedBannedOrGuestComment() {
        when(persistence.findCommentState(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentState(COMMENT_ID, COMMENTER_ID, null, "VISIBLE", true, null)));
        BusinessException nonOwner = assertThrows(BusinessException.class,
                () -> service.editOwnComment(ARTICLE_ID, COMMENT_ID, OTHER_USER_ID, "<p>改</p>"));
        assertEquals(403, nonOwner.getStatus());

        when(persistence.findCommentState(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentState(COMMENT_ID, COMMENTER_ID, null, "DELETED", true, null)));
        BusinessException deleted = assertThrows(BusinessException.class,
                () -> service.editOwnComment(ARTICLE_ID, COMMENT_ID, COMMENTER_ID, "<p>改</p>"));
        assertEquals(404, deleted.getStatus());

        when(persistence.findCommentState(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentState(COMMENT_ID, COMMENTER_ID, null, "VISIBLE", false, null)));
        BusinessException banned = assertThrows(BusinessException.class,
                () -> service.editOwnComment(ARTICLE_ID, COMMENT_ID, COMMENTER_ID, "<p>改</p>"));
        assertEquals(403, banned.getStatus());

        when(persistence.findCommentState(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentState(COMMENT_ID, COMMENTER_ID, null, "VISIBLE", true, "游客甲")));
        BusinessException guest = assertThrows(BusinessException.class,
                () -> service.editOwnComment(ARTICLE_ID, COMMENT_ID, COMMENTER_ID, "<p>改</p>"));
        assertEquals(403, guest.getStatus());

        verify(persistence, never()).updateOwnComment(anyLong(), anyLong(), anyLong(), anyString(), anyString());
    }
}
