package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.api.SearchContentUseCase;
import com.eypasoft.euframe.content.api.query.AuthorWorkSort;
import com.eypasoft.euframe.content.api.query.ContentSearchView;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthorContentControllerTest {

    @Test
    void listsAllOwnedStatusesForAuthenticatedCreator() {
        SearchContentUseCase useCase = mock(SearchContentUseCase.class);
        AuthenticatedUser user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(9L);
        var item = new ContentSearchView.Item(
                1, 9, "阿绫", "https://cdn.example/a.png", "Draft", "Summary", null,
                ArticleType.VIDEO, ArticleStatus.DRAFT,
                ContentRating.GENERAL, List.of(), 0, 0, Instant.now(), Instant.now());
        var page = new PageResult<>(
                List.of(item), 1, 1, 0, 20, true, true, false, 1);
        when(useCase.ownedBy(9, null, 1, 20)).thenReturn(page);

        var response = new AuthorContentController(useCase, viewer -> ContentRating.GENERAL).myArticles(user, null, 1, 20);

        assertEquals(ArticleStatus.DRAFT, response.data().content().getFirst().status());
        verify(useCase).ownedBy(9, null, 1, 20);
    }

    @Test
    void rejectsAnonymousCreatorList() {
        SearchContentUseCase useCase = mock(SearchContentUseCase.class);

        assertThrows(com.eypasoft.euframe.common.exception.BusinessException.class,
                () -> new AuthorContentController(useCase, viewer -> ContentRating.GENERAL).myArticles(null, null, 1, 20));
    }

    @Test
    void forwardsDefaultAndExplicitSortAndKeywordAndRejectsInvalidSort() throws Exception {
        SearchContentUseCase useCase = mock(SearchContentUseCase.class);
        PageResult<ContentSearchView.Item> empty = PageResult.empty(0, 20);
        when(useCase.byAuthor(9L, null, AuthorWorkSort.LATEST, null, 1, 20, ContentRating.GENERAL)).thenReturn(empty);
        when(useCase.byAuthor(9L, ArticleType.VIDEO, AuthorWorkSort.VIEWS, "starlight", 1, 20, ContentRating.GENERAL))
                .thenReturn(empty);
        when(useCase.byAuthor(9L, null, AuthorWorkSort.LIKES, null, 2, 10, ContentRating.GENERAL))
                .thenReturn(PageResult.empty(1, 10));

        AuthorContentController controller = new AuthorContentController(useCase, viewer -> ContentRating.GENERAL);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();

        mvc.perform(get("/api/v1/content/authors/9/articles"))
                .andExpect(status().isOk());
        verify(useCase).byAuthor(9L, null, AuthorWorkSort.LATEST, null, 1, 20, ContentRating.GENERAL);

        mvc.perform(get("/api/v1/content/authors/9/articles")
                        .param("type", "VIDEO")
                        .param("sort", "VIEWS")
                        .param("keyword", "starlight"))
                .andExpect(status().isOk());
        verify(useCase).byAuthor(9L, ArticleType.VIDEO, AuthorWorkSort.VIEWS, "starlight", 1, 20, ContentRating.GENERAL);

        mvc.perform(get("/api/v1/content/authors/9/articles")
                        .param("sort", "LIKES")
                        .param("page", "2")
                        .param("size", "10"))
                .andExpect(status().isOk());
        verify(useCase).byAuthor(9L, null, AuthorWorkSort.LIKES, null, 2, 10, ContentRating.GENERAL);

        mvc.perform(get("/api/v1/content/authors/9/articles")
                        .param("sort", "INVALID"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsKeywordLongerThan100Characters() throws Exception {
        SearchContentUseCase useCase = mock(SearchContentUseCase.class);
        AuthorContentController controller = new AuthorContentController(useCase, viewer -> ContentRating.GENERAL);
        Method method = AuthorContentController.class.getMethod(
                "articles", long.class, ArticleType.class, AuthorWorkSort.class, String.class, int.class, int.class,
                com.eypasoft.euframe.common.security.AuthenticatedAccount.class);
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            var violations = validator.forExecutables().validateParameters(
                    controller, method, new Object[]{9L, null, AuthorWorkSort.LATEST, "a".repeat(101), 1, 20, null});
            assertFalse(violations.isEmpty());
        }
    }
}
