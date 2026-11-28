package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.recommendation.engine.application.port.in.HomeFeedMetricsQuery;
import com.eypasoft.euframe.recommendation.engine.application.query.HomeFeedMetricsView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 首页个性化推荐的线上指标：各路召回（推荐理由）每天的曝光、点击。和兴趣引导选项同属内容运营，编辑即可查看；
 * 只有聚合计数，不含任何人的行为。
 *
 * <p>只依赖推荐模块的入站端口——admin 是 BFF。</p>
 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/recommendation/metrics")
@Validated
public class AdminRecommendationMetricsController {
    private final HomeFeedMetricsQuery metrics;

    public AdminRecommendationMetricsController(HomeFeedMetricsQuery metrics) {
        this.metrics = metrics;
    }

    @GetMapping(produces = "application/json")
    public ApiData<HomeFeedMetricsView> recent(
            @RequestParam(defaultValue = "14") @Min(1) @Max(HomeFeedMetricsQuery.MAX_DAYS) int days,
            @RequestParam(defaultValue = "ALL") String scope) {
        return new ApiData<>(metrics.recentMetrics(days, scope));
    }
}
