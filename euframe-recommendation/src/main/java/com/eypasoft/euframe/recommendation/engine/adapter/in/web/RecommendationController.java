package com.eypasoft.euframe.recommendation.engine.adapter.in.web;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.application.port.in.GetRecommendationsUseCase;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecommendationViewer;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecordRecommendationExposureUseCase;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationPage;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;
import java.util.UUID;

/**
 * 首页「推荐」。游客也能访问（热度排序）：SecurityConfig 对这一路 GET 放行，其余子路径都要登录。
 *
 * <pre>
 *   GET  /api/v1/recommendations          一页推荐（个性化时每张卡片带推荐理由）
 *   POST /api/v1/recommendations/exposures  按批次记录实际曝光和点击
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/recommendations")
@Validated
public class RecommendationController {
    private final GetRecommendationsUseCase recommendations;
    private final GetViewerContentRatingUseCase viewerRatings;
    private final RecordRecommendationExposureUseCase exposures;

    public RecommendationController(GetRecommendationsUseCase recommendations,
                                    GetViewerContentRatingUseCase viewerRatings,
                                    RecordRecommendationExposureUseCase exposures) {
        this.recommendations = recommendations;
        this.viewerRatings = viewerRatings;
        this.exposures = exposures;
    }

    /** @param seed 换一换的种子，只在第一页传 */
    @GetMapping(produces = "application/json")
    public ApiData<RecommendationPage> page(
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
        return new ApiData<>(recommendations.page(who, cursor, size, seed, ContentScope.parse(type, category)));
    }

    @PostMapping("/exposures")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void exposure(@Valid @RequestBody ExposureRequest request,
                                 @AuthenticationPrincipal AuthenticatedAccount viewer) {
        if (viewer == null || viewer.getId() == null) throw new BusinessException(401, "请先登录");
        exposures.record(RecommendationViewer.member(viewer.getId(), viewerRatings.viewerRating(viewer)),
                request.batchId().toString(), ContentScope.parse(request.type(), request.category()),
                request.articleIds(), request.clicked());
    }

    record ExposureRequest(@NotNull UUID batchId, @Size(max = 16) String type, @Size(max = 64) String category,
                           @NotNull @Size(min = 1, max = 50) List<@NotNull @Positive Long> articleIds, boolean clicked) { }
}
