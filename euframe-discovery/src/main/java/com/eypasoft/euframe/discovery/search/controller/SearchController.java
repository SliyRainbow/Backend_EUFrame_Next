package com.eypasoft.euframe.discovery.search.controller;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.api.query.ContentSearchCriteria;
import com.eypasoft.euframe.discovery.search.dto.SearchResponse;
import com.eypasoft.euframe.discovery.search.dto.TrendingTermView;
import com.eypasoft.euframe.discovery.search.service.SearchService;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/search")
@Validated
public class SearchController {

    private final SearchService searchService;
    private final GetViewerContentRatingUseCase viewerRatings;

    public SearchController(SearchService searchService, GetViewerContentRatingUseCase viewerRatings) {
        this.searchService = searchService;
        this.viewerRatings = viewerRatings;
    }

    @GetMapping(value = "/suggest", produces = "application/json")
    public ApiData<List<String>> suggest(
            @RequestParam @Size(max = 200) String keyword,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        if (keyword == null || keyword.trim().isEmpty()) return new ApiData<>(List.of());
        return new ApiData<>(searchService.getSuggestions(keyword, viewerRatings.viewerRating(viewer)));
    }

    @GetMapping(value = "/trending", produces = "application/json")
    public ApiData<List<TrendingTermView>> trending(
            @RequestParam(defaultValue = "10") @Min(1) @Max(10) int limit,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        return new ApiData<>(searchService.getTrendingTerms(limit, viewerRatings.viewerRating(viewer)));
    }

    // 按品类概览；综合文章流使用 /result?type=ALL 的统一分页。
    @GetMapping(value = "/overview", produces = "application/json")
    public ApiData<SearchResponse> overview(
            @RequestParam @Size(max = 200) String keyword,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        if (keyword == null || keyword.trim().isEmpty()) return new ApiData<>(new SearchResponse());
        return new ApiData<>(searchService.searchOverview(keyword, viewerRatings.viewerRating(viewer), forumViewer(viewer)));
    }

    public ApiData<PageResult<?>> searchResult(
            String keyword,
            String type,
            int page,
            int size,
            AuthenticatedAccount viewer,
            String tag
    ) {
        return searchResult(keyword, type, page, size, viewer, tag, null, null, null, null);
    }

    @GetMapping(value = "/result", produces = "application/json")
    public ApiData<PageResult<?>> searchResult(
            @RequestParam(defaultValue = "") @Size(max = 200) String keyword,
            @RequestParam @Size(max = 32) String type,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal AuthenticatedAccount viewer,
            @RequestParam(required = false) @Size(max = 60) String tag,
            @RequestParam(required = false) List<String> tags,
            @RequestParam(required = false) List<String> excludeTags,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String publishedWithin
    ) {
        boolean hasExtendedParams = hasText(sort) || hasText(publishedWithin)
                || (tags != null && !tags.isEmpty())
                || (excludeTags != null && !excludeTags.isEmpty());
        if (hasExtendedParams) {
            ContentSearchCriteria.of(keyword, null, sort, publishedWithin, tag, tags, excludeTags);
        }
        boolean hasKeyword = hasText(keyword);
        boolean hasIncludedTags = hasText(tag) || hasAnyNonBlankTag(tags);
        if (!hasKeyword && !hasIncludedTags) {
            var window = PageSizePolicy.PUBLIC.fromOneBased(page, size);
            return new ApiData<>(PageResult.empty(window.number(), window.size()));
        }
        if (!hasExtendedParams) {
            return new ApiData<>(searchService.searchByType(keyword, type, page, size, viewerRatings.viewerRating(viewer), forumViewer(viewer), tag));
        }
        return new ApiData<>(searchService.searchByType(
                keyword, type, page, size, viewerRatings.viewerRating(viewer), forumViewer(viewer),
                tag, tags, excludeTags, sort, publishedWithin));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static boolean hasAnyNonBlankTag(List<String> rawTags) {
        if (rawTags == null || rawTags.isEmpty()) return false;
        for (String entry : rawTags) {
            if (entry == null || entry.isBlank()) continue;
            for (String piece : entry.split(",")) {
                if (!piece.isBlank()) return true;
            }
        }
        return false;
    }

    private static ForumSearchViewer forumViewer(AuthenticatedAccount viewer) {
        if (viewer == null) return ForumSearchViewer.anonymous();
        return ForumSearchViewer.ofAccount(viewer.getId(), viewer.getRole());
    }
}
