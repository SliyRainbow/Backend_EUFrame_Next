package com.eypasoft.euframe.engagement.interaction.application;

import org.mockito.Mockito;

import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentViewerPolicy;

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
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 老站游客的评论：账号是承接它们的系统占位账号，署名却要用游客当时填的昵称，也没有头像、没有主页可去。
 * 回复游客的评论同理，「回复 某某」写的是那位游客。署名怎么存、怎么读见 JdbcInteractionPersistenceIntegrationTest。
 */
class ArticleCommentLegacyGuestTest {
    private static final long ARTICLE_ID = 45L;
    private static final long VIEWER = 7L;
    private static final long PLACEHOLDER = 8L;

    @Test
    void signsGuestCommentsAndRepliesToGuestsWithTheGuestsOwnNames() {
        InteractionPersistencePort persistence = mock(InteractionPersistencePort.class);
        ArticleInteractionAccessPort access = mock(ArticleInteractionAccessPort.class);
        CommentAuthorDirectoryPort authors = mock(CommentAuthorDirectoryPort.class);
        when(access.canInteract(eq(ARTICLE_ID), any())).thenReturn(true);
        when(authors.findByIds(any())).thenReturn(Map.of(
                PLACEHOLDER, new AuthorSummary(PLACEHOLDER, "历史访客", "/avatars/placeholder.png"),
                VIEWER, new AuthorSummary(VIEWER, "看客", null)));
        CommentRecord answer = new CommentRecord(901L, VIEWER, PLACEHOLDER, "回你", "", Instant.EPOCH, 0, false,
                List.of(), List.of(), true, null, "小马迷");
        CommentRecord guest = new CommentRecord(900L, PLACEHOLDER, null, "好看", "", Instant.EPOCH, 2, false,
                List.of(), List.of(answer), true, "小马迷", null);
        when(persistence.findComments(eq(ARTICLE_ID), anyLong(), isNull(), anyInt(), anyBoolean()))
                .thenReturn(new CommentSlice(List.of(guest), null, false));
        ArticleInteractionService service = new ArticleInteractionService(persistence, access, authors,
                mock(CommentNotificationPort.class), userId -> { }, new JsoupCommentSanitizer(), mock(UserSanctionQuery.class),
                mock(RuntimeSettingsProvider.class), Mockito.mock(CommentViewerPolicy.class));

        CommentView view = service.getComments(ARTICLE_ID, VIEWER, null, 20, CommentSort.LATEST).items().getFirst();

        assertEquals("小马迷", view.author());
        assertEquals("", view.avatarUrl());
        assertTrue(view.authorGuest());
        assertFalse(view.authorBanned());
        assertEquals("好看", view.content());
        CommentView reply = view.children().getFirst();
        assertEquals("看客", reply.author());
        assertFalse(reply.authorGuest());
        assertEquals("小马迷", reply.replyToUser());
        assertTrue(reply.replyToGuest());
    }

    @Test
    void creatingAReplyToALegacyGuestCommentPreservesTheGuestDisplayName() {
        InteractionPersistencePort persistence = mock(InteractionPersistencePort.class);
        ArticleInteractionAccessPort access = mock(ArticleInteractionAccessPort.class);
        CommentAuthorDirectoryPort authors = mock(CommentAuthorDirectoryPort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(access.canInteract(eq(ARTICLE_ID), any())).thenReturn(true);
        when(settings.allowComments()).thenReturn(true);
        when(settings.sensitiveWordMatcher()).thenReturn(com.eypasoft.euframe.common.utils.SensitiveWordMatcher.EMPTY);
        when(persistence.findVisibleComment(ARTICLE_ID, 900L)).thenReturn(java.util.Optional.of(
                new InteractionPersistencePort.CommentTarget(900L, PLACEHOLDER, null, true, "小马迷")));
        when(persistence.isUserInThread(ARTICLE_ID, 900L, PLACEHOLDER)).thenReturn(true);
        CommentRecord stored = new CommentRecord(902L, VIEWER, PLACEHOLDER, "同好握爪", "<p>同好握爪</p>",
                Instant.EPOCH, 0, false, List.of(), List.of(), true, null, "小马迷");
        when(persistence.createComment(eq(ARTICLE_ID), eq(VIEWER), eq(900L), eq(PLACEHOLDER),
                eq("同好握爪"), any(), eq(List.of()), eq(false), eq("小马迷"))).thenReturn(stored);
        when(authors.findByIds(any())).thenReturn(Map.of(
                PLACEHOLDER, new AuthorSummary(PLACEHOLDER, "历史访客", "/avatars/placeholder.png"),
                VIEWER, new AuthorSummary(VIEWER, "看客", null)));

        ArticleInteractionService service = new ArticleInteractionService(persistence, access, authors,
                mock(CommentNotificationPort.class), userId -> { }, new JsoupCommentSanitizer(), mock(UserSanctionQuery.class),
                settings, Mockito.mock(CommentViewerPolicy.class));

        CommentView created = service.createComment(ARTICLE_ID, VIEWER,
                new com.eypasoft.euframe.engagement.interaction.application.port.in.ArticleInteractionUseCase.CreateComment(
                        "同好握爪", 900L, null, List.of(), false));

        assertEquals("小马迷", created.replyToUser());
        assertTrue(created.replyToGuest());
    }
}
