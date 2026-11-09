package com.eypasoft.euframe.search.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.search.dto.SearchResponse;
import com.eypasoft.euframe.search.service.SearchService;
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
@RequestMapping("/api/search")
@Validated
public class SearchController {

    private final SearchService searchService;
    private final GetViewerContentRatingUseCase viewerRatings;

    public SearchController(SearchService searchService, GetViewerContentRatingUseCase viewerRatings) {
        this.searchService = searchService;
        this.viewerRatings = viewerRatings;
    }

    @GetMapping("/suggest")
    public Result<List<String>> suggest(
            @RequestParam @Size(max = 200) String keyword,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        if (keyword == null || keyword.trim().isEmpty()) return Result.success(List.of());
        return Result.success(searchService.getSuggestions(keyword, viewerRatings.viewerRating(viewer)));
    }

    // 按品类概览；综合文章流使用 /result?type=ALL 的统一分页。
    @GetMapping("/overview")
    public Result<SearchResponse> overview(
            @RequestParam @Size(max = 200) String keyword,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        if (keyword == null || keyword.trim().isEmpty()) return Result.success(new SearchResponse());
        return Result.success(searchService.searchOverview(keyword, viewerRatings.viewerRating(viewer), forumViewer(viewer)));
    }

    @GetMapping("/result")
    public Result<?> searchResult(
            @RequestParam(defaultValue = "") @Size(max = 200) String keyword,
            @RequestParam @Size(max = 32) String type,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal AuthenticatedAccount viewer,
            @RequestParam(required = false) @Size(max = 60) String tag
    ) {
        if ((keyword == null || keyword.isBlank()) && (tag == null || tag.isBlank())) return Result.success(null);
        return Result.success(searchService.searchByType(keyword, type, page, size, viewerRatings.viewerRating(viewer), forumViewer(viewer), tag));
    }

    private static ForumSearchViewer forumViewer(AuthenticatedAccount viewer) {
        if (viewer == null) return ForumSearchViewer.anonymous();
        return ForumSearchViewer.ofAccount(viewer.getId(), viewer.getRole());
    }
}
