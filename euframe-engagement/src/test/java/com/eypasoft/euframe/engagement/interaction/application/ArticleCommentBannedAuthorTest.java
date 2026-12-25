package com.eypasoft.euframe.engagement.interaction.application;

import org.mockito.Mockito;

import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentViewerPolicy;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.engagement.interaction.adapter.out.sanitization.JsoupCommentSanitizer;
import com.eypasoft.euframe.engagement.interaction.application.port.in.ArticleInteractionUseCase.CommentSort;
import com.eypasoft.euframe.engagement.interaction.application.port.in.ArticleInteractionUseCase.CommentView;
import com.eypasoft.euframe.engagement.interaction.application.port.out.ArticleInteractionAccessPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentAuthorDirectoryPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentNotificationPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort.CommentRecord;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort.CommentSlice;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort.CommentTarget;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 封禁账号的评论：楼层照留（别人对它的回复还要有着落），内容与提及换成屏蔽提示；
 * 被屏蔽的评论不能再点赞，取消已有的赞不受影响。作者是否正常由 SQL 读出（见 JdbcInteractionPersistenceIntegrationTest）。
 */
class ArticleCommentBannedAuthorTest {
    private static final long ARTICLE_ID = 45L;
    private static final long VIEWER = 7L;
    private static final long BANNED = 8L;
    private static final long COMMENT_ID = 900L;

    private InteractionPersistencePort persistence;
    private ArticleInteractionService service;

    @BeforeEach
    void setUp() {
        persistence = mock(InteractionPersistencePort.class);
        ArticleInteractionAccessPort access = mock(ArticleInteractionAccessPort.class);
        CommentAuthorDirectoryPort authors = mock(CommentAuthorDirectoryPort.class);
        when(access.canInteract(eq(ARTICLE_ID), any())).thenReturn(true);
        when(authors.findByIds(any())).thenReturn(Map.of(
                BANNED, new AuthorSummary(BANNED, "被封禁的人", null),
                VIEWER, new AuthorSummary(VIEWER, "看客", null)));
        UserSanctionQuery sanctions = mock(UserSanctionQuery.class);
        when(sanctions.findActiveMute(anyLong())).thenReturn(Optional.empty());
        service = new ArticleInteractionService(persistence, access, authors, mock(CommentNotificationPort.class),
                userId -> { }, new JsoupCommentSanitizer(), sanctions, mock(RuntimeSettingsProvider.class), Mockito.mock(CommentViewerPolicy.class));
    }

    @Test
    void masksABannedAccountsCommentButKeepsTheRepliesToIt() {
        CommentRecord reply = comment(COMMENT_ID + 1, VIEWER, "<p>回他</p>", List.of(), true);
        CommentRecord banned = new CommentRecord(COMMENT_ID, BANNED, null, "广告", "<p>广告 @看客</p>", Instant.EPOCH,
                3, false, List.of(VIEWER), List.of(reply), false, null, null);
        when(persistence.findComments(eq(ARTICLE_ID), anyLong(), isNull(), anyInt(), anyBoolean()))
                .thenReturn(new CommentSlice(List.of(banned), null, false));

        CommentView view = service.getComments(ARTICLE_ID, VIEWER, null, 20, CommentSort.LATEST).items().getFirst();

        assertTrue(view.authorBanned());
        assertEquals("", view.content());
        assertEquals("", view.contentHtml());
        assertTrue(view.mentions().isEmpty());
        assertEquals("被封禁的人", view.author());
        assertEquals(3, view.likes());
        CommentView kept = view.children().getFirst();
        assertFalse(kept.authorBanned());
        assertEquals("<p>回他</p>", kept.contentHtml());
    }

    @Test
    void refusesToLikeABannedAccountsCommentButLetsAnExistingLikeGo() {
        when(persistence.findVisibleComment(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentTarget(COMMENT_ID, BANNED, null, false)));

        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.addCommentLike(ARTICLE_ID, COMMENT_ID, VIEWER)).getStatus());
        verify(persistence, never()).addCommentLike(anyLong(), anyLong(), anyLong());

        assertFalse(service.removeCommentLike(ARTICLE_ID, COMMENT_ID, VIEWER));
        verify(persistence).removeCommentLike(ARTICLE_ID, COMMENT_ID, VIEWER);
    }

    private static CommentRecord comment(long id, long userId, String html, List<CommentRecord> children, boolean active) {
        return new CommentRecord(id, userId, null, html, html, Instant.EPOCH, 0, false, List.of(), children, active,
                null, null);
    }
}
