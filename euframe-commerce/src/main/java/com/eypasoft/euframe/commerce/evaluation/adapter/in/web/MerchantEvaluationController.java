package com.eypasoft.euframe.commerce.evaluation.adapter.in.web;

import com.eypasoft.euframe.commerce.evaluation.adapter.in.web.dto.PublicEvaluationResponse;
import com.eypasoft.euframe.commerce.evaluation.application.MerchantEvaluationService;
import com.eypasoft.euframe.commerce.evaluation.application.ReplyFilter;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 商户后台的评价：看本店收到的评价、逐条回复。
 *
 * <p>没有删除、修改、屏蔽端点——商户对评价只有回复权。接口不接受 merchantId：
 * 看哪家店由登录者的店铺成员身份决定。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/merchant/evaluations")
@Validated
public class MerchantEvaluationController {

    private final MerchantEvaluationService evaluations;

    public MerchantEvaluationController(MerchantEvaluationService evaluations) {
        this.evaluations = evaluations;
    }

    /**
     * @param replied all / replied / unreplied
     */
    @GetMapping(produces = "application/json")
    public ApiData<PageResult<PublicEvaluationResponse>> list(
            @RequestParam(defaultValue = "all") @Size(max = 16) String replied,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        ReplyFilter filter = EvaluationWebSupport.parseFilter(ReplyFilter.class, replied);
        return new ApiData<>(evaluations.list(EvaluationWebSupport.requireLogin(user), filter,
                new PageWindow(page - 1, size)).map(PublicEvaluationResponse::of));
    }

    @PostMapping(value = "/{evaluationId}/reply", produces = "application/json")
    public ApiData<PublicEvaluationResponse> reply(@PathVariable long evaluationId,
                                                  @Valid @RequestBody ReplyRequest request,
                                                  @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(PublicEvaluationResponse.of(
                evaluations.reply(EvaluationWebSupport.requireLogin(user), evaluationId, request.content())));
    }

    record ReplyRequest(@NotBlank @Size(max = ProductEvaluation.REPLY_MAX_LENGTH) String content) {
    }
}
