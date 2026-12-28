package com.eypasoft.euframe.recommendation.engine.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.recommendation.engine.application.port.in.ExplainRecommendationsUseCase;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationExplanationView;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 推荐的可解释性：他自己的兴趣画像、一张推荐卡片的「不感兴趣」选项。都是他本人的数据，要求登录
 * （SecurityConfig 里 /api/v1/recommendations/** 默认要求登录，只放行首页推荐与相关推荐两个 GET）。
 */
@RestController
@RequestMapping("/api/v1/recommendations")
@Validated
public class RecommendationExplanationController {
    private final ExplainRecommendationsUseCase explanations;
    private final GetViewerContentRatingUseCase viewerRatings;

    public RecommendationExplanationController(ExplainRecommendationsUseCase explanations,
                                               GetViewerContentRatingUseCase viewerRatings) {
        this.explanations = explanations;
        this.viewerRatings = viewerRatings;
    }

    @GetMapping(value = "/profile", produces = "application/json")
    public ApiData<RecommendationExplanationView.InterestProfile> interestProfile(
            @AuthenticationPrincipal AuthenticatedAccount viewer) {
        return new ApiData<>(explanations.interestProfile(AuthenticatedPrincipals.requireUserId(viewer, "请先登录"), viewerRatings.viewerRating(viewer)));
    }

    @GetMapping(value = "/targets/{articleId}", produces = "application/json")
    public ApiData<RecommendationExplanationView.FeedbackTargets> feedbackTargets(
            @PathVariable @Positive long articleId,
            @AuthenticationPrincipal AuthenticatedAccount viewer) {
        return new ApiData<>(explanations.feedbackTargets(
                AuthenticatedPrincipals.requireUserId(viewer, "请先登录"), articleId, viewerRatings.viewerRating(viewer)));
    }
}
