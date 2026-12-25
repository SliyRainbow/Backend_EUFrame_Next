package com.eypasoft.euframe.engagement.interaction.application;

import org.mockito.Mockito;

import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentViewerPolicy;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.engagement.interaction.adapter.out.sanitization.JsoupCommentSanitizer;
import com.eypasoft.euframe.engagement.interaction.application.port.in.ArticleInteractionUseCase.CreateComment;
import com.eypasoft.euframe.engagement.interaction.application.port.out.ArticleInteractionAccessPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentAuthorDirectoryPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentNotificationPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort.CommentRecord;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 点赞、评论是推荐的输入：真的变了才通知（推荐据此作废他暂存的结果），重复点赞、取消没赞过的不通知。 */
class ArticleEngagementChangeTest {
    private static final long ARTICLE_ID = 45L;
    private static final long ACTOR = 7L;

    private final List<Long> changed = new ArrayList<>();
    private InteractionPersistencePort persistence;
    private ArticleInteractionService service;

    @BeforeEach
    void setUp() {
        persistence = mock(InteractionPersistencePort.class);
        ArticleInteractionAccessPort access = mock(ArticleInteractionAccessPort.class);
        UserSanctionQuery sanctions = mock(UserSanctionQuery.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        CommentAuthorDirectoryPort authors = mock(CommentAuthorDirectoryPort.class);
        when(access.canInteract(eq(ARTICLE_ID), any())).thenReturn(true);
        when(sanctions.findActiveMute(anyLong())).thenReturn(Optional.empty());
        when(settings.allowComments()).thenReturn(true);
        when(authors.findByIds(any())).thenReturn(Map.of());
        service = new ArticleInteractionService(persistence, access, authors, mock(CommentNotificationPort.class),
                changed::add, new JsoupCommentSanitizer(), sanctions, settings, Mockito.mock(CommentViewerPolicy.class));
    }

    @Test
    void onlyALikeThatChangedSomethingIsReported() {
        when(persistence.addArticleLike(ARTICLE_ID, ACTOR)).thenReturn(true, false);
        when(persistence.removeArticleLike(ARTICLE_ID, ACTOR)).thenReturn(true, false);

        service.addArticleLike(ARTICLE_ID, ACTOR);
        service.addArticleLike(ARTICLE_ID, ACTOR);
        service.removeArticleLike(ARTICLE_ID, ACTOR);
        service.removeArticleLike(ARTICLE_ID, ACTOR);

        assertEquals(List.of(ACTOR, ACTOR), changed);
    }

    @Test
    void aNewCommentIsReported() {
        when(persistence.createComment(eq(ARTICLE_ID), eq(ACTOR), isNull(), isNull(), anyString(), anyString(), any()))
                .thenReturn(new CommentRecord(1L, ACTOR, null, "hi", "<p>hi</p>", Instant.EPOCH, 0, false,
                        List.of(), List.of(), true, null, null));

        service.createComment(ARTICLE_ID, ACTOR, new CreateComment("hi", null, null, null));

        assertEquals(List.of(ACTOR), changed);
    }
}
