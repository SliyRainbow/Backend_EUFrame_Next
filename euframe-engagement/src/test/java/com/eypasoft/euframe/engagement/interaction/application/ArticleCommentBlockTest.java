package com.eypasoft.euframe.engagement.interaction.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.engagement.interaction.adapter.out.sanitization.JsoupCommentSanitizer;
import com.eypasoft.euframe.engagement.interaction.application.port.in.ArticleInteractionUseCase;
import com.eypasoft.euframe.engagement.interaction.application.port.out.ArticleInteractionAccessPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentAuthorDirectoryPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentNotificationPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentViewerPolicy;
import com.eypasoft.euframe.engagement.interaction.application.port.out.EngagementChangePort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import com.eypasoft.euframe.user.api.UserBlockDirectory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ArticleCommentBlockTest {
    private static final long ARTICLE_ID = 100L;
    private static final long ARTICLE_AUTHOR = 10L;
    private static final long PARENT_AUTHOR = 20L;
    private static final long REPLY_TARGET_AUTHOR = 25L;
    private static final long BLOCKED_ACTOR = 30L;
    private static final long VIEWER = 40L;
    private static final long STAFF = 99L;

    private InteractionPersistencePort persistence;
    private UserBlockDirectory userBlocks;
    private ArticleInteractionService service;

    @BeforeEach
    void setUp() {
        persistence = mock(InteractionPersistencePort.class);
        ArticleInteractionAccessPort access = mock(ArticleInteractionAccessPort.class);
        CommentAuthorDirectoryPort authors = mock(CommentAuthorDirectoryPort.class);
        CommentNotificationPort notifications = mock(CommentNotificationPort.class);
        EngagementChangePort engagementChanges = mock(EngagementChangePort.class);
        UserSanctionQuery sanctions = mock(UserSanctionQuery.class);
        CommentViewerPolicy viewers = mock(CommentViewerPolicy.class);
        userBlocks = mock(UserBlockDirectory.class);

        when(access.canInteract(anyLong(), any())).thenReturn(true);
        when(sanctions.findActiveMute(anyLong())).thenReturn(Optional.empty());
        when(authors.findByIds(any())).thenReturn(Map.of());
        when(persistence.findArticleSummary(ARTICLE_ID))
                .thenReturn(Optional.of(new InteractionPersistencePort.ArticleSummary(ARTICLE_ID, ARTICLE_AUTHOR, "Title", "LITERATURE")));

        service = new ArticleInteractionService(
                persistence, access, authors, notifications, engagementChanges,
                new JsoupCommentSanitizer(), sanctions, RuntimeSettingsProvider.DEFAULTS,
                viewers, Optional.empty(), userBlocks
        );
    }

    @Test
    void rejectsCommentWith403WhenArticleAuthorBlockedActor() {
        when(userBlocks.isBlocked(ARTICLE_AUTHOR, BLOCKED_ACTOR)).thenReturn(true);

        assertThatThrownBy(() -> service.createComment(ARTICLE_ID, BLOCKED_ACTOR,
                new ArticleInteractionUseCase.CreateComment("hello", null, null, List.of())))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(403);
                    assertThat(ex.getMessageKey()).isEqualTo("interaction.blocked_by_author");
                });
        verify(persistence, never()).createComment(anyLong(), anyLong(), any(), any(), anyString(), anyString(), anyList());
    }

    @Test
    void rejectsReplyWith403WhenParentCommentAuthorBlockedActor() {
        when(userBlocks.isBlocked(ARTICLE_AUTHOR, BLOCKED_ACTOR)).thenReturn(false);
        when(userBlocks.isBlocked(PARENT_AUTHOR, BLOCKED_ACTOR)).thenReturn(true);
        when(persistence.findVisibleComment(ARTICLE_ID, 5L))
                .thenReturn(Optional.of(new InteractionPersistencePort.CommentTarget(5L, PARENT_AUTHOR, null, true)));
        when(persistence.isUserInThread(ARTICLE_ID, 5L, PARENT_AUTHOR)).thenReturn(true);

        assertThatThrownBy(() -> service.createComment(ARTICLE_ID, BLOCKED_ACTOR,
                new ArticleInteractionUseCase.CreateComment("reply", 5L, null, List.of())))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(403));
        verify(persistence, never()).createComment(anyLong(), anyLong(), any(), any(), anyString(), anyString(), anyList());
    }

    @Test
    void rejectsReplyWith403WhenExplicitReplyToUserBlockedActor() {
        when(userBlocks.isBlocked(ARTICLE_AUTHOR, BLOCKED_ACTOR)).thenReturn(false);
        when(userBlocks.isBlocked(PARENT_AUTHOR, BLOCKED_ACTOR)).thenReturn(false);
        when(userBlocks.isBlocked(REPLY_TARGET_AUTHOR, BLOCKED_ACTOR)).thenReturn(true);
        when(persistence.findVisibleComment(ARTICLE_ID, 5L))
                .thenReturn(Optional.of(new InteractionPersistencePort.CommentTarget(5L, PARENT_AUTHOR, null, true)));
        when(persistence.isUserInThread(ARTICLE_ID, 5L, REPLY_TARGET_AUTHOR)).thenReturn(true);

        assertThatThrownBy(() -> service.createComment(ARTICLE_ID, BLOCKED_ACTOR,
                new ArticleInteractionUseCase.CreateComment("reply", 5L, REPLY_TARGET_AUTHOR, List.of())))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(403));
        verify(persistence, never()).createComment(anyLong(), anyLong(), any(), any(), anyString(), anyString(), anyList());
    }

    @Test
    void allowsExemptStaffToCommentEvenIfBlockExists() {
        when(userBlocks.isBlocked(ARTICLE_AUTHOR, STAFF)).thenReturn(false);
        var created = new InteractionPersistencePort.CommentRecord(
                88L, STAFF, null, "mod note", "<p>mod note</p>", Instant.now(),
                0L, false, List.of(), List.of(), true, null, null, 0L);
        when(persistence.createComment(eq(ARTICLE_ID), eq(STAFF), eq(null), eq(null), anyString(), anyString(), anyList()))
                .thenReturn(created);

        var view = service.createComment(ARTICLE_ID, STAFF,
                new ArticleInteractionUseCase.CreateComment("mod note", null, null, List.of()));
        assertThat(view.id()).isEqualTo("88");
    }

    @Test
    void passesBlockedAuthorsToPersistenceForRegularViewerAndSkipsFilterForStaffViewer() {
        Set<Long> blocked = Set.of(BLOCKED_ACTOR);
        when(userBlocks.blockedUserIdsForViewer(VIEWER)).thenReturn(blocked);
        when(persistence.findComments(ARTICLE_ID, VIEWER, null, 20, false, blocked))
                .thenReturn(new InteractionPersistencePort.CommentSlice(List.of(), null, false));

        service.getComments(ARTICLE_ID, VIEWER, null, 20, ArticleInteractionUseCase.CommentSort.LATEST);
        verify(persistence).findComments(ARTICLE_ID, VIEWER, null, 20, false, blocked);

        when(userBlocks.blockedUserIdsForViewer(STAFF)).thenReturn(Set.of());
        when(persistence.findComments(ARTICLE_ID, STAFF, null, 20, false))
                .thenReturn(new InteractionPersistencePort.CommentSlice(List.of(), null, false));

        service.getComments(ARTICLE_ID, STAFF, null, 20, ArticleInteractionUseCase.CommentSort.LATEST);
        verify(persistence).findComments(ARTICLE_ID, STAFF, null, 20, false);
        verify(persistence, never()).findComments(eq(ARTICLE_ID), eq(STAFF), any(), eq(20), anyBoolean(), any());
    }

    @Test
    void hidesBlockedRootWhenExpandingChildrenForRegularViewer() {
        when(userBlocks.blockedUserIdsForViewer(VIEWER)).thenReturn(Set.of(BLOCKED_ACTOR));
        when(persistence.findVisibleComment(ARTICLE_ID, 7L))
                .thenReturn(Optional.of(new InteractionPersistencePort.CommentTarget(7L, BLOCKED_ACTOR, null, true)));

        assertThatThrownBy(() -> service.getChildren(ARTICLE_ID, 7L, VIEWER, null, 20))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(404));
    }
}
