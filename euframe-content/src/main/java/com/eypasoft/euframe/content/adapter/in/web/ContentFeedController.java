package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.port.in.GetContentFeedUseCase;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/content/feed")
@Validated
public class ContentFeedController {
    private final GetContentFeedUseCase feed;
    private final GetViewerContentRatingUseCase viewerRatings;

    public ContentFeedController(GetContentFeedUseCase feed, GetViewerContentRatingUseCase viewerRatings) {
        this.feed = feed;
        this.viewerRatings = viewerRatings;
    }

    @GetMapping(produces = "application/json")
    public ApiData<ContentFeedView.Page> getFeed(
            @RequestParam(required = false) @Size(max = 32) String type,
            @RequestParam(defaultValue = "latest") @Size(max = 32) String sort,
            @RequestParam(required = false) @Size(max = 256) String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) @Size(max = 64) String category,
            @RequestParam(required = false) Long seed,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        return new ApiData<>(feed.getFeed(type, sort, cursor, size, viewerRatings.viewerRating(viewer), category, seed));
    }
}
