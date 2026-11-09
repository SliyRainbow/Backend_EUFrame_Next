package com.eypasoft.euframe.search.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.search.service.SearchService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;

class SearchControllerTest {

    @Test
    void exactTagDoesNotRequireATextKeyword() {
        SearchService service = mock(SearchService.class);
        SearchController controller = new SearchController(service, viewer -> ContentRating.GENERAL);
        controller.searchResult("", "ALL", 1, 20, null, "C++ & MLP");
        verify(service).searchByType("", "ALL", 1, 20, ContentRating.GENERAL,
                com.eypasoft.euframe.forum.application.query.ForumSearchViewer.anonymous(), "C++ & MLP");
    }

    @Test
    void blankSuggestionKeywordReturnsEmptyResultWithoutSearching() {
        SearchService service = mock(SearchService.class);
        SearchController controller = new SearchController(service, viewer -> ContentRating.GENERAL);

        Result<java.util.List<String>> result = controller.suggest("   ", null);

        assertThat(result.getData()).isEmpty();
        verifyNoInteractions(service);
    }
}
