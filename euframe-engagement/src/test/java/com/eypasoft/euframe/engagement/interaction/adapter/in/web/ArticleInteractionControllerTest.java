package com.eypasoft.euframe.engagement.interaction.adapter.in.web;

import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.engagement.interaction.application.port.in.ArticleInteractionUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ArticleInteractionControllerTest {
    @Test
    void createCommentDoesNotBypassReviewForRegularUser() {
        var useCase = mock(ArticleInteractionUseCase.class);
        var controller = new ArticleInteractionController(useCase);
        var user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(7L);
        Authentication authentication = new TestingAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        var request = new ArticleInteractionController.CreateCommentRequest("hello", null, null, List.of());

        controller.createComment(42L, user, authentication, request);

        verify(useCase).createComment(
                42L,
                7L,
                new ArticleInteractionUseCase.CreateComment("hello", null, null, List.of(), false)
        );
    }

    @Test
    void createCommentBypassesReviewForAdminAndEditor() {
        var useCase = mock(ArticleInteractionUseCase.class);
        var controller = new ArticleInteractionController(useCase);
        var user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(9L);
        var request = new ArticleInteractionController.CreateCommentRequest("mod note", 10L, 11L, List.of(12L));

        Authentication adminAuth = new TestingAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        controller.createComment(42L, user, adminAuth, request);

        Authentication editorAuth = new TestingAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_EDITOR")));
        controller.createComment(43L, user, editorAuth, request);

        verify(useCase).createComment(
                42L,
                9L,
                new ArticleInteractionUseCase.CreateComment("mod note", 10L, 11L, List.of(12L), true)
        );
        verify(useCase).createComment(
                43L,
                9L,
                new ArticleInteractionUseCase.CreateComment("mod note", 10L, 11L, List.of(12L), true)
        );
    }

    @Test
    void createCommentHandlesNullOrUnauthenticatedAuthenticationSafely() {
        var useCase = mock(ArticleInteractionUseCase.class);
        var controller = new ArticleInteractionController(useCase);
        var user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(7L);
        var request = new ArticleInteractionController.CreateCommentRequest("hello", null, null, List.of());

        controller.createComment(42L, user, null, request);

        Authentication unauthenticated = new TestingAuthenticationToken(user, null, "ROLE_ADMIN");
        unauthenticated.setAuthenticated(false);
        controller.createComment(43L, user, unauthenticated, request);

        verify(useCase).createComment(
                42L,
                7L,
                new ArticleInteractionUseCase.CreateComment("hello", null, null, List.of(), false)
        );
        verify(useCase).createComment(
                43L,
                7L,
                new ArticleInteractionUseCase.CreateComment("hello", null, null, List.of(), false)
        );
    }

    @Test
    void createCommentRejectsAnonymousPrincipal() {
        var useCase = mock(ArticleInteractionUseCase.class);
        var controller = new ArticleInteractionController(useCase);
        var request = new ArticleInteractionController.CreateCommentRequest("hello", null, null, List.of());

        assertThatThrownBy(() -> controller.createComment(42L, null, null, request))
                .hasMessage("请先登录");
        verifyNoInteractions(useCase);
    }
}
