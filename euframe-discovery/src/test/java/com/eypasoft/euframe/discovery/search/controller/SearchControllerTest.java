package com.eypasoft.euframe.discovery.search.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.discovery.search.dto.TrendingTermView;
import com.eypasoft.euframe.discovery.search.service.SearchService;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.lang.reflect.Method;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

    @Test
    void trendingForwardsViewerContentRatingClearanceAndLimit() {
        SearchService service = mock(SearchService.class);
        AuthenticatedAccount adultViewer = mock(AuthenticatedAccount.class);
        List<TrendingTermView> generalTerms = List.of(new TrendingTermView("动画", 101L, 12, 8.5));
        List<TrendingTermView> adultTerms = List.of(
                new TrendingTermView("动画", 101L, 12, 8.5),
                new TrendingTermView("成人向", 202L, 5, 4.2));
        when(service.getTrendingTerms(10, ContentRating.GENERAL)).thenReturn(generalTerms);
        when(service.getTrendingTerms(5, ContentRating.ADULT)).thenReturn(adultTerms);

        SearchController controller = new SearchController(
                service,
                viewer -> viewer == adultViewer ? ContentRating.ADULT : ContentRating.GENERAL
        );

        ApiData<List<TrendingTermView>> guestResponse = controller.trending(10, null);
        assertThat(guestResponse.data()).containsExactlyElementsOf(generalTerms);

        ApiData<List<TrendingTermView>> adultResponse = controller.trending(5, adultViewer);
        assertThat(adultResponse.data()).containsExactlyElementsOf(adultTerms);

        verify(service).getTrendingTerms(10, ContentRating.GENERAL);
        verify(service).getTrendingTerms(5, ContentRating.ADULT);
    }

    @Test
    void trendingEndpointDefaultsLimitToTenAndSerializesTagIdAsString() throws Exception {
        SearchService service = mock(SearchService.class);
        when(service.getTrendingTerms(10, ContentRating.GENERAL)).thenReturn(List.of(
                new TrendingTermView("音乐", 9007199254740993L, 42, 12.5)
        ));
        SearchController controller = new SearchController(service, viewer -> ContentRating.GENERAL);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter parameter) {
                        return parameter.hasParameterAnnotation(AuthenticationPrincipal.class);
                    }

                    @Override
                    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                                  NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
                        return null;
                    }
                })
                .build();

        mvc.perform(get("/api/v1/search/trending"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].term").value("音乐"))
                .andExpect(jsonPath("$.data[0].tagId").value("9007199254740993"))
                .andExpect(jsonPath("$.data[0].count").value(42))
                .andExpect(jsonPath("$.data[0].score").value(12.5));

        verify(service).getTrendingTerms(10, ContentRating.GENERAL);
    }

    @Test
    void trendingParameterValidationBoundsLimitBetweenOneAndTen() throws Exception {
        SearchService service = mock(SearchService.class);
        SearchController controller = new SearchController(service, viewer -> ContentRating.GENERAL);
        Method method = SearchController.class.getMethod("trending", int.class, AuthenticatedAccount.class);

        try (var factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            var executableValidator = validator.forExecutables();

            assertThat(executableValidator.validateParameters(controller, method, new Object[]{0, null}))
                    .isNotEmpty();
            assertThat(executableValidator.validateParameters(controller, method, new Object[]{11, null}))
                    .isNotEmpty();
            assertThat(executableValidator.validateParameters(controller, method, new Object[]{1, null}))
                    .isEmpty();
            assertThat(executableValidator.validateParameters(controller, method, new Object[]{10, null}))
                    .isEmpty();
        }
    }
}
