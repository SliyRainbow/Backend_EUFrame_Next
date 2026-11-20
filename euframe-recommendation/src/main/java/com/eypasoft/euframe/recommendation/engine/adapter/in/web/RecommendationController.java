package com.eypasoft.euframe.recommendation.engine.adapter.in.web;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.application.port.in.GetRecommendationsUseCase;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecommendationViewer;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecordHomeFeedClickUseCase;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecordRecommendationExposureUseCase;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationPage;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;
import java.util.UUID;

/**
 * 首页「推荐」。游客也能访问（热度排序）：SecurityConfig 对这一路 GET 放行，其余子路径都要登录。
 *
 * <pre>
 *   GET  /api/recommendations          一页推荐（个性化时每张卡片带推荐理由）
 *   POST /api/recommendations/clicks   他点开了其中一部（线上指标）
 * </pre>
 */
@RestController
@RequestMapping("/api/recommendations")
@Validated
public class RecommendationController {
    private final GetRecommendationsUseCase recommendations;
    private final RecordHomeFeedClickUseCase clicks;
    private final GetViewerContentRatingUseCase viewerRatings;
    private final RecordRecommendationExposureUseCase exposures;

    public RecommendationController(GetRecommendationsUseCase recommendations,
                                    RecordHomeFeedClickUseCase clicks,
                                    GetViewerContentRatingUseCase viewerRatings,
                                    RecordRecommendationExposureUseCase exposures) {
        this.recommendations = recommendations;
        this.clicks = clicks;
        this.viewerRatings = viewerRatings;
        this.exposures = exposures;
    }

    /** @param seed 换一换的种子，只在第一页传 */
    @GetMapping
    public Result<RecommendationPage> page(
            @RequestParam(required = false) @Size(max = 256) String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
            @RequestParam(required = false) @Positive Long seed,
            @RequestParam(required = false) @Size(max = 16) String type,
            @RequestParam(required = false) @Size(max = 64) String category,
            @AuthenticationPrincipal AuthenticatedAccount viewer
    ) {
        ContentRating rating = viewerRatings.viewerRating(viewer);
        RecommendationViewer who = viewer == null || viewer.getId() == null
                ? RecommendationViewer.guest(rating)
                : RecommendationViewer.member(viewer.getId(), rating);
        return Result.success(recommendations.page(who, cursor, size, seed, ContentScope.parse(type, category)));
    }

    /** 前端在他点开个性化推荐里的一张卡片时发（keepalive，不等回应）；没给他看过、已经点过的静默忽略。 */
    @PostMapping("/clicks")
    public Result<Void> click(@Valid @RequestBody ClickRequest request,
                              @AuthenticationPrincipal AuthenticatedAccount viewer) {
        // 路由本身要求登录；这里再挡一次，匹配规则哪天被改松也不会拿空主体去写
        if (viewer == null || viewer.getId() == null) throw new BusinessException(401, "请先登录");
        clicks.recordClick(viewer.getId(), request.articleId(), request.reason());
        return Result.success(null);
    }

    /** @param reason 卡片上显示的推荐理由那一路，推荐接口给的原样带回 */
    record ClickRequest(@NotNull @Positive Long articleId, @NotNull RecallChannel reason) { }

    @PostMapping("/exposures")
    public Result<Void> exposure(@Valid @RequestBody ExposureRequest request,
                                 @AuthenticationPrincipal AuthenticatedAccount viewer) {
        if (viewer == null || viewer.getId() == null) throw new BusinessException(401, "请先登录");
        exposures.record(RecommendationViewer.member(viewer.getId(), viewerRatings.viewerRating(viewer)),
                request.batchId().toString(), ContentScope.parse(request.type(), request.category()),
                request.articleIds(), request.clicked());
        return Result.success(null);
    }

    record ExposureRequest(@NotNull UUID batchId, @Size(max = 16) String type, @Size(max = 64) String category,
                           @NotNull @Size(min = 1, max = 50) List<@NotNull @Positive Long> articleIds, boolean clicked) { }
}
