package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.SearchContentUseCase;
import com.eypasoft.euframe.content.application.query.ContentSearchView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
        var page = new com.eypasoft.euframe.common.model.PageResult<>(
                List.of(item), 1, 1, 0, 20, true, true, false, 1);
        when(useCase.ownedBy(9, null, 1, 20)).thenReturn(page);

        var response = new AuthorContentController(useCase, viewer -> ContentRating.GENERAL).myArticles(user, null, 1, 20);

        assertEquals(ArticleStatus.DRAFT, response.getData().content().getFirst().status());
        verify(useCase).ownedBy(9, null, 1, 20);
    }

    @Test
    void rejectsAnonymousCreatorList() {
        SearchContentUseCase useCase = mock(SearchContentUseCase.class);

        assertThrows(com.eypasoft.euframe.common.exception.BusinessException.class,
                () -> new AuthorContentController(useCase, viewer -> ContentRating.GENERAL).myArticles(null, null, 1, 20));
    }
}
