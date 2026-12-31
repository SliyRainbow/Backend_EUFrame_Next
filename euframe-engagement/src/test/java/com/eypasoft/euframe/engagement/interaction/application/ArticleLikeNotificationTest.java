package com.eypasoft.euframe.engagement.interaction.application;

import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.engagement.interaction.adapter.out.sanitization.JsoupCommentSanitizer;
import com.eypasoft.euframe.engagement.interaction.application.port.out.ArticleInteractionAccessPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentAuthorDirectoryPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentNotificationPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentNotificationPort.CommentNotification;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentViewerPolicy;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort.ArticleSummary;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort.CommentTarget;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 作品点赞与评论点赞通知：仅在首次点赞且非本人（及非历史游客评论）时发送，带稳定幂等键。 */
class ArticleLikeNotificationTest {
    private static final long ARTICLE_ID = 45L;
    private static final long AUTHOR_ID = 10L;
    private static final long COMMENT_ID = 301L;
    private static final long COMMENT_AUTHOR_ID = 20L;
    private static final long ACTOR_ID = 7L;

    private InteractionPersistencePort persistence;
    private CommentAuthorDirectoryPort authors;
    private CommentNotificationPort notifications;
    private ArticleInteractionService service;

    @BeforeEach
    void setUp() {
        persistence = mock(InteractionPersistencePort.class);
        ArticleInteractionAccessPort access = mock(ArticleInteractionAccessPort.class);
        authors = mock(CommentAuthorDirectoryPort.class);
        notifications = mock(CommentNotificationPort.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        UserSanctionQuery sanctions = mock(UserSanctionQuery.class);

        when(access.canInteract(eq(ARTICLE_ID), any())).thenReturn(true);
        when(persistence.findArticleSummary(ARTICLE_ID))
                .thenReturn(Optional.of(new ArticleSummary(ARTICLE_ID, AUTHOR_ID, "星空下的独奏", "MUSIC")));
        when(authors.findByIds(Set.of(ACTOR_ID)))
                .thenReturn(Map.of(ACTOR_ID, new AuthorSummary(ACTOR_ID, "小马粉丝", null)));

        service = new ArticleInteractionService(
                persistence, access, authors, notifications, userId -> { },
                new JsoupCommentSanitizer(), sanctions, settings, mock(CommentViewerPolicy.class));
    }

    @Test
    void articleLikeNotifiesWorkAuthorOnNewInsert() {
        when(persistence.addArticleLike(ARTICLE_ID, ACTOR_ID)).thenReturn(true);

        service.addArticleLike(ARTICLE_ID, ACTOR_ID);

        ArgumentCaptor<CommentNotification> captor = ArgumentCaptor.forClass(CommentNotification.class);
        verify(notifications).publish(captor.capture());
        CommentNotification sent = captor.getValue();
        assertEquals(AUTHOR_ID, sent.recipientId());
        assertEquals("ARTICLE_LIKE", sent.type());
        assertEquals(ACTOR_ID, sent.actorId());
        assertEquals(ARTICLE_ID, sent.articleId());
        assertEquals("星空下的独奏", sent.payload().get("articleTitle"));
        assertEquals("MUSIC", sent.payload().get("articleType"));
        assertEquals("小马粉丝", sent.payload().get("actorName"));
        assertEquals("ARTICLE_LIKE:" + ARTICLE_ID + ":" + ACTOR_ID, sent.dedupeKey());
    }

    @Test
    void duplicateArticleLikeDoesNotPublishNotification() {
        when(persistence.addArticleLike(ARTICLE_ID, ACTOR_ID)).thenReturn(false);

        service.addArticleLike(ARTICLE_ID, ACTOR_ID);

        verifyNoInteractions(notifications);
    }

    @Test
    void selfArticleLikeDoesNotPublishNotification() {
        when(persistence.addArticleLike(ARTICLE_ID, AUTHOR_ID)).thenReturn(true);

        service.addArticleLike(ARTICLE_ID, AUTHOR_ID);

        verifyNoInteractions(notifications);
    }

    @Test
    void commentLikeNotifiesCommentAuthorOnNewInsert() {
        when(persistence.findVisibleComment(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentTarget(COMMENT_ID, COMMENT_AUTHOR_ID, null, true, null, "旋律太棒了")));
        when(persistence.addCommentLike(ARTICLE_ID, COMMENT_ID, ACTOR_ID)).thenReturn(true);

        service.addCommentLike(ARTICLE_ID, COMMENT_ID, ACTOR_ID);

        ArgumentCaptor<CommentNotification> captor = ArgumentCaptor.forClass(CommentNotification.class);
        verify(notifications).publish(captor.capture());
        CommentNotification sent = captor.getValue();
        assertEquals(COMMENT_AUTHOR_ID, sent.recipientId());
        assertEquals("ARTICLE_COMMENT_LIKE", sent.type());
        assertEquals(ACTOR_ID, sent.actorId());
        assertEquals(ARTICLE_ID, sent.articleId());
        assertEquals("星空下的独奏", sent.payload().get("articleTitle"));
        assertEquals("MUSIC", sent.payload().get("articleType"));
        assertEquals(Long.toString(COMMENT_ID), sent.payload().get("commentId"));
        assertEquals("旋律太棒了", sent.payload().get("excerpt"));
        assertEquals("小马粉丝", sent.payload().get("actorName"));
        assertEquals("ARTICLE_COMMENT_LIKE:" + COMMENT_ID + ":" + ACTOR_ID, sent.dedupeKey());
    }

    @Test
    void duplicateCommentLikeDoesNotPublishNotification() {
        when(persistence.findVisibleComment(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentTarget(COMMENT_ID, COMMENT_AUTHOR_ID, null, true, null, "旋律太棒了")));
        when(persistence.addCommentLike(ARTICLE_ID, COMMENT_ID, ACTOR_ID)).thenReturn(false);

        service.addCommentLike(ARTICLE_ID, COMMENT_ID, ACTOR_ID);

        verifyNoInteractions(notifications);
    }

    @Test
    void selfCommentLikeDoesNotPublishNotification() {
        when(persistence.findVisibleComment(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentTarget(COMMENT_ID, COMMENT_AUTHOR_ID, null, true, null, "自赞评论")));
        when(persistence.addCommentLike(ARTICLE_ID, COMMENT_ID, COMMENT_AUTHOR_ID)).thenReturn(true);

        service.addCommentLike(ARTICLE_ID, COMMENT_ID, COMMENT_AUTHOR_ID);

        verifyNoInteractions(notifications);
    }

    @Test
    void legacyGuestCommentLikeDoesNotPublishNotification() {
        when(persistence.findVisibleComment(ARTICLE_ID, COMMENT_ID))
                .thenReturn(Optional.of(new CommentTarget(COMMENT_ID, COMMENT_AUTHOR_ID, null, true, "历史游客", "老评论")));
        when(persistence.addCommentLike(ARTICLE_ID, COMMENT_ID, ACTOR_ID)).thenReturn(true);

        service.addCommentLike(ARTICLE_ID, COMMENT_ID, ACTOR_ID);

        verifyNoInteractions(notifications);
    }
}
