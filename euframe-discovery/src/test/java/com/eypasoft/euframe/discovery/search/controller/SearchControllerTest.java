package com.eypasoft.euframe.discovery.search.controller;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.discovery.search.service.SearchService;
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
    void blankResultsKeepThePageContractWithoutSearching() {
        var search = mock(SearchService.class);
        var result = new SearchController(search, viewer -> ContentRating.GENERAL)
                .searchResult("", "ALL", 2, 100, null, null).data();
        assertThat(result.content()).isEmpty();
        assertThat(result.number()).isOne();
        assertThat(result.size()).isEqualTo(50);
        assertThat(result.first()).isFalse();
        verifyNoInteractions(search);
    }

    @Test
    void blankSuggestionKeywordReturnsEmptyResultWithoutSearching() {
        SearchService service = mock(SearchService.class);
        SearchController controller = new SearchController(service, viewer -> ContentRating.GENERAL);

        ApiData<java.util.List<String>> result = controller.suggest("   ", null);

        assertThat(result.data()).isEmpty();
        verifyNoInteractions(service);
    }
}
