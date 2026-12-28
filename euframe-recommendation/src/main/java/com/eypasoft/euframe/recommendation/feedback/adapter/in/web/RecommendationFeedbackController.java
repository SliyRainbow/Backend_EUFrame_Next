package com.eypasoft.euframe.recommendation.feedback.adapter.in.web;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.recommendation.feedback.application.port.in.ManageRecommendationFeedbackUseCase;
import com.eypasoft.euframe.recommendation.feedback.application.query.RecommendationFeedbackView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理当前用户对作品、作者和标签的不感兴趣反馈。
 *
 * <p>全部操作要求登录，仅处理当前用户数据。PUT 和 DELETE 支持幂等重试，列表用于推荐偏好设置。</p>
 */
@RestController
@RequestMapping("/api/v1/recommendations/feedback")
@Validated
public class RecommendationFeedbackController {
    private final ManageRecommendationFeedbackUseCase feedback;
    private final GetViewerContentRatingUseCase viewerRatings;

    public RecommendationFeedbackController(ManageRecommendationFeedbackUseCase feedback,
                                            GetViewerContentRatingUseCase viewerRatings) {
        this.feedback = feedback;
        this.viewerRatings = viewerRatings;
    }

    @PutMapping("/articles/{articleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void dismissArticle(@PathVariable @Positive long articleId,
                                       @AuthenticationPrincipal AuthenticatedAccount viewer) {
        feedback.dismissArticle(AuthenticatedPrincipals.requireUserId(viewer, "请先登录"), articleId, viewerRatings.viewerRating(viewer));
    }

    @DeleteMapping("/articles/{articleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restoreArticle(@PathVariable @Positive long articleId,
                                       @AuthenticationPrincipal AuthenticatedAccount viewer) {
        feedback.restoreArticle(AuthenticatedPrincipals.requireUserId(viewer, "请先登录"), articleId);
    }

    @DeleteMapping(value = "/articles", produces = "application/json")
    public ApiData<RestoreResponse> restoreAllArticles(@AuthenticationPrincipal AuthenticatedAccount viewer) {
        return new ApiData<>(new RestoreResponse(feedback.restoreAllArticles(AuthenticatedPrincipals.requireUserId(viewer, "请先登录"))));
    }

    @GetMapping(value = "/articles", produces = "application/json")
    public ApiData<PageResult<RecommendationFeedbackView.DismissedArticle>> dismissedArticles(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        return new ApiData<>(feedback.dismissedArticles(AuthenticatedPrincipals.requireUserId(viewer, "请先登录"), page, size, viewerRatings.viewerRating(viewer)));
    }

    @PutMapping("/authors/{authorId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void muteAuthor(@PathVariable @Positive long authorId,
                                   @AuthenticationPrincipal AuthenticatedAccount viewer) {
        feedback.muteAuthor(AuthenticatedPrincipals.requireUserId(viewer, "请先登录"), authorId);
    }

    @DeleteMapping("/authors/{authorId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unmuteAuthor(@PathVariable @Positive long authorId,
                                     @AuthenticationPrincipal AuthenticatedAccount viewer) {
        feedback.unmuteAuthor(AuthenticatedPrincipals.requireUserId(viewer, "请先登录"), authorId);
    }

    @GetMapping(value = "/authors", produces = "application/json")
    public ApiData<List<RecommendationFeedbackView.MutedAuthor>> mutedAuthors(
            @AuthenticationPrincipal AuthenticatedAccount viewer) {
        return new ApiData<>(feedback.mutedAuthors(AuthenticatedPrincipals.requireUserId(viewer, "请先登录")));
    }

    @PutMapping("/tags/{tagId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void muteTag(@PathVariable @Positive long tagId,
                                @AuthenticationPrincipal AuthenticatedAccount viewer) {
        feedback.muteTag(AuthenticatedPrincipals.requireUserId(viewer, "请先登录"), tagId);
    }

    @DeleteMapping("/tags/{tagId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unmuteTag(@PathVariable @Positive long tagId,
                                  @AuthenticationPrincipal AuthenticatedAccount viewer) {
        feedback.unmuteTag(AuthenticatedPrincipals.requireUserId(viewer, "请先登录"), tagId);
    }

    @GetMapping(value = "/tags", produces = "application/json")
    public ApiData<List<RecommendationFeedbackView.MutedTag>> mutedTags(
            @AuthenticationPrincipal AuthenticatedAccount viewer) {
        return new ApiData<>(feedback.mutedTags(AuthenticatedPrincipals.requireUserId(viewer, "请先登录")));
    }

    public record RestoreResponse(int restored) { }
}
