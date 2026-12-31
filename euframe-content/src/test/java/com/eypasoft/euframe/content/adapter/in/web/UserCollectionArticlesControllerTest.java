package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.api.SearchContentUseCase;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.ContentSearchView;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserCollectionArticlesControllerTest {

    private static PageResult<ContentSearchView.Item> emptyPage() {
        return new PageResult<>(List.of(), 0, 0, 0, 20, true, true, true, 0);
    }

    @Test
    void forwardsUnfilteredRequestForAnonymousViewer() {
        SearchContentUseCase useCase = mock(SearchContentUseCase.class);
        when(useCase.favorites(42L, null, null, null, null, 1, 20, ContentRating.GENERAL)).thenReturn(emptyPage());

        var controller = new UserCollectionArticlesController(useCase, viewer -> ContentRating.GENERAL);
        var response = controller.articles(42L, null, 1, 20, null, null, null);

        assertEquals(0, response.data().totalElements());
        verify(useCase).favorites(42L, null, null, null, null, 1, 20, ContentRating.GENERAL);
    }

    @Test
    void parsesTypeCaseInsensitivelyAndForwardsKeywordWithCollectionId() {
        SearchContentUseCase useCase = mock(SearchContentUseCase.class);
        AuthenticatedAccount viewer = mock(AuthenticatedAccount.class);
        when(viewer.getId()).thenReturn(42L);
        when(useCase.favorites(42L, 42L, 9L, ArticleType.MUSIC, "flutter", 2, 10, ContentRating.TEEN))
                .thenReturn(emptyPage());

        var controller = new UserCollectionArticlesController(useCase, account -> ContentRating.TEEN);
        controller.articles(42L, 9L, 2, 10, " music ", "flutter", viewer);

        verify(useCase).favorites(42L, 42L, 9L, ArticleType.MUSIC, "flutter", 2, 10, ContentRating.TEEN);
    }

    @Test
    void treatsAllAndBlankTypeAsUnfiltered() {
        SearchContentUseCase useCase = mock(SearchContentUseCase.class);
        when(useCase.favorites(42L, null, null, null, "star", 1, 20, ContentRating.GENERAL)).thenReturn(emptyPage());

        var controller = new UserCollectionArticlesController(useCase, viewer -> ContentRating.GENERAL);
        controller.articles(42L, null, 1, 20, "all", "star", null);
        controller.articles(42L, null, 1, 20, "   ", "star", null);

        verify(useCase, org.mockito.Mockito.times(2))
                .favorites(42L, null, null, null, "star", 1, 20, ContentRating.GENERAL);
    }

    @Test
    void rejectsUnsupportedArticleTypeWith400() {
        SearchContentUseCase useCase = mock(SearchContentUseCase.class);
        var controller = new UserCollectionArticlesController(useCase, viewer -> ContentRating.GENERAL);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> controller.articles(42L, null, 1, 20, "PODCAST", null, null));

        assertEquals(400, exception.getStatus());
    }
}
