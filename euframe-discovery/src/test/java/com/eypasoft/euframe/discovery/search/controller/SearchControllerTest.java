package com.eypasoft.euframe.discovery.search.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.discovery.search.service.SearchService;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

    @Test
    void multiTagQueryWithoutKeywordForwardsExtendedFilterParameters() {
        SearchService service = mock(SearchService.class);
        SearchController controller = new SearchController(service, viewer -> ContentRating.TEEN);

        controller.searchResult("", "LITERATURE", 1, 20, null, "legacyTag",
                List.of("tagA,tagB"), List.of("excludeA"), "POPULAR", "MONTH");

        verify(service).searchByType("", "LITERATURE", 1, 20, ContentRating.TEEN, ForumSearchViewer.anonymous(),
                "legacyTag", List.of("tagA,tagB"), List.of("excludeA"), "POPULAR", "MONTH");
    }

    @Test
    void blankKeywordAndBlankTagsReturnEmptyWithoutSearching() {
        SearchService service = mock(SearchService.class);
        SearchController controller = new SearchController(service, viewer -> ContentRating.GENERAL);

        var result = controller.searchResult("   ", "ALL", 1, 20, null, null,
                List.of(" , "), List.of("excluded"), "NEWEST", "WEEK").data();

        assertThat(result.content()).isEmpty();
        verifyNoInteractions(service);
    }

    @Test
    void rejectsOversizedTagListsLongTagsAndInvalidSortOrWindowParameters() {
        SearchService service = mock(SearchService.class);
        SearchController controller = new SearchController(service, viewer -> ContentRating.GENERAL);

        List<String> elevenTags = IntStream.rangeClosed(1, 11).mapToObj(i -> "tag" + i).toList();
        assertThatThrownBy(() -> controller.searchResult("pony", "ALL", 1, 20, null, null,
                elevenTags, null, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(400));

        assertThatThrownBy(() -> controller.searchResult("pony", "ALL", 1, 20, null, null,
                null, elevenTags, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(400));

        // 10 distinct tags via legacy tag + 9 tags passes; adding 1 more (11th) fails
        List<String> tenTags = IntStream.rangeClosed(1, 10).mapToObj(i -> "tag" + i).toList();
        assertThatThrownBy(() -> controller.searchResult("pony", "ALL", 1, 20, null, "legacyTag",
                tenTags, null, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(400));

        String sixtyOneChars = "a".repeat(61);
        assertThatThrownBy(() -> controller.searchResult("pony", "ALL", 1, 20, null, null,
                List.of(sixtyOneChars), null, null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(400));

        assertThatThrownBy(() -> controller.searchResult("pony", "ALL", 1, 20, null, null,
                null, List.of(sixtyOneChars), null, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(400));

        assertThatThrownBy(() -> controller.searchResult("pony", "ALL", 1, 20, null, null,
                null, null, "MOST_VIEWED", null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(400));

        assertThatThrownBy(() -> controller.searchResult("pony", "ALL", 1, 20, null, null,
                null, null, null, "DECADE"))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(400));

        verifyNoInteractions(service);
    }
}
