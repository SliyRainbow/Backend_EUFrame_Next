package com.eypasoft.euframe.recommendation.feedback.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.recommendation.feedback.application.port.in.ManageRecommendationFeedbackUseCase;
import com.eypasoft.euframe.recommendation.feedback.application.query.RecommendationFeedbackView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 自己的「不感兴趣」。路径里没有用户 id：只能管自己的。整组路由在 SecurityConfig 里要求登录。
 *
 * <pre>
 *   PUT/DELETE /api/recommendations/feedback/articles/{articleId}   不想看这部 / 恢复
 *   DELETE     /api/recommendations/feedback/articles               全部恢复
 *   PUT/DELETE /api/recommendations/feedback/authors/{authorId}     不想看这位作者 / 恢复
 *   PUT/DELETE /api/recommendations/feedback/tags/{tagId}           不想看这个标签 / 恢复
 *   GET        …/articles?page&amp;size、…/authors、…/tags            推荐设置里「不想看的内容」页的列表
 * </pre>
 * PUT 与 DELETE 都是幂等的：重复标记只刷新时间，恢复没标过的什么也不做。
 */
@RestController
@RequestMapping("/api/recommendations/feedback")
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
    public Result<Void> dismissArticle(@PathVariable @Positive long articleId,
                                       @AuthenticationPrincipal AuthenticatedAccount viewer) {
        feedback.dismissArticle(userIdOf(viewer), articleId, viewerRatings.viewerRating(viewer));
        return Result.success(null);
    }

    @DeleteMapping("/articles/{articleId}")
    public Result<Void> restoreArticle(@PathVariable @Positive long articleId,
                                       @AuthenticationPrincipal AuthenticatedAccount viewer) {
        feedback.restoreArticle(userIdOf(viewer), articleId);
        return Result.success(null);
    }

    @DeleteMapping("/articles")
    public Result<RestoreResponse> restoreAllArticles(@AuthenticationPrincipal AuthenticatedAccount viewer) {
        return Result.success(new RestoreResponse(feedback.restoreAllArticles(userIdOf(viewer))));
    }

    @GetMapping("/articles")
    public Result<PageResult<RecommendationFeedbackView.DismissedArticle>> dismissedArticles(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        return Result.success(feedback.dismissedArticles(userIdOf(viewer), page, size, viewerRatings.viewerRating(viewer)));
    }

    @PutMapping("/authors/{authorId}")
    public Result<Void> muteAuthor(@PathVariable @Positive long authorId,
                                   @AuthenticationPrincipal AuthenticatedAccount viewer) {
        feedback.muteAuthor(userIdOf(viewer), authorId);
        return Result.success(null);
    }

    @DeleteMapping("/authors/{authorId}")
    public Result<Void> unmuteAuthor(@PathVariable @Positive long authorId,
                                     @AuthenticationPrincipal AuthenticatedAccount viewer) {
        feedback.unmuteAuthor(userIdOf(viewer), authorId);
        return Result.success(null);
    }

    @GetMapping("/authors")
    public Result<List<RecommendationFeedbackView.MutedAuthor>> mutedAuthors(
            @AuthenticationPrincipal AuthenticatedAccount viewer) {
        return Result.success(feedback.mutedAuthors(userIdOf(viewer)));
    }

    @PutMapping("/tags/{tagId}")
    public Result<Void> muteTag(@PathVariable @Positive long tagId,
                                @AuthenticationPrincipal AuthenticatedAccount viewer) {
        feedback.muteTag(userIdOf(viewer), tagId);
        return Result.success(null);
    }

    @DeleteMapping("/tags/{tagId}")
    public Result<Void> unmuteTag(@PathVariable @Positive long tagId,
                                  @AuthenticationPrincipal AuthenticatedAccount viewer) {
        feedback.unmuteTag(userIdOf(viewer), tagId);
        return Result.success(null);
    }

    @GetMapping("/tags")
    public Result<List<RecommendationFeedbackView.MutedTag>> mutedTags(
            @AuthenticationPrincipal AuthenticatedAccount viewer) {
        return Result.success(feedback.mutedTags(userIdOf(viewer)));
    }

    public record RestoreResponse(int restored) { }

    private static long userIdOf(AuthenticatedAccount viewer) {
        // 路由本身要求登录；这里再挡一次，匹配规则哪天被改松也不会拿空主体去读写
        if (viewer == null || viewer.getId() == null) throw new BusinessException(401, "请先登录");
        return viewer.getId();
    }
}
