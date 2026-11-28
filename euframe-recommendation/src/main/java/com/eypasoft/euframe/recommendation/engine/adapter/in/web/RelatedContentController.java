package com.eypasoft.euframe.recommendation.engine.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.recommendation.engine.application.port.in.GetRelatedContentUseCase;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 详情页「相关推荐」。游客也能看：SecurityConfig 对这一路 GET 放行。 */
@RestController
@RequestMapping("/api/v1/recommendations/related")
@Validated
public class RelatedContentController {
    private final GetRelatedContentUseCase related;
    private final GetViewerContentRatingUseCase viewerRatings;

    public RelatedContentController(GetRelatedContentUseCase related, GetViewerContentRatingUseCase viewerRatings) {
        this.related = related;
        this.viewerRatings = viewerRatings;
    }

    @GetMapping(value = "/{articleId}", produces = "application/json")
    public ApiData<List<ContentFeedView.Item>> related(
            @PathVariable @Positive long articleId,
            @RequestParam(defaultValue = "8") @Min(1) @Max(GetRelatedContentUseCase.MAX_SIZE) int size,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        Long viewerId = viewer == null ? null : viewer.getId();
        return new ApiData<>(related.related(viewerId, articleId, size, viewerRatings.viewerRating(viewer)));
    }
}
