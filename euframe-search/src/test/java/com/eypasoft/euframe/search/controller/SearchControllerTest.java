package com.eypasoft.euframe.search.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.search.service.SearchService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class SearchControllerTest {

    @Test
    void blankSuggestionKeywordReturnsEmptyResultWithoutSearching() {
        SearchService service = mock(SearchService.class);
        SearchController controller = new SearchController(service, viewer -> ContentRating.GENERAL);

        Result<java.util.List<String>> result = controller.suggest("   ", null);

        assertThat(result.getData()).isEmpty();
        verifyNoInteractions(service);
    }
}
