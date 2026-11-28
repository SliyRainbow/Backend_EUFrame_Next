package com.eypasoft.euframe.commerce.evaluation.adapter.in.web;

import com.eypasoft.euframe.commerce.evaluation.adapter.in.web.dto.EvaluationSummaryResponse;
import com.eypasoft.euframe.commerce.evaluation.adapter.in.web.dto.PublicEvaluationResponse;
import com.eypasoft.euframe.commerce.evaluation.application.EvaluationFilter;
import com.eypasoft.euframe.commerce.evaluation.application.StorefrontEvaluationService;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 商品页上的评价：汇总与列表。
 *
 * <p>挂在 {@code /api/v1/commerce/storefront/} 下面，因此与店面商品同一条安全规则——
 * GET 对游客开放（SecurityConfig 里 {@code GET /api/v1/commerce/storefront/**} 是 permitAll）。
 * 买家不登录也该能看评价，这正是评价存在的意义。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/storefront/products/{productId}")
@Validated
public class StorefrontEvaluationController {

    private final StorefrontEvaluationService evaluations;

    public StorefrontEvaluationController(StorefrontEvaluationService evaluations) {
        this.evaluations = evaluations;
    }

    /**
     * @param filter all / with_images / positive / neutral / negative
     */
    @GetMapping(value = "/evaluations", produces = "application/json")
    public ApiData<PageResult<PublicEvaluationResponse>> list(
            @PathVariable long productId,
            @RequestParam(defaultValue = "all") @Size(max = 16) String filter,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(30) int size
    ) {
        EvaluationFilter parsed = EvaluationWebSupport.parseFilter(EvaluationFilter.class, filter);
        return new ApiData<>(evaluations.list(productId, parsed, new PageWindow(page - 1, size))
                .map(PublicEvaluationResponse::of));
    }

    @GetMapping(value = "/evaluations/summary", produces = "application/json")
    public ApiData<EvaluationSummaryResponse> summary(@PathVariable long productId) {
        return new ApiData<>(EvaluationSummaryResponse.of(evaluations.summary(productId)));
    }
}
