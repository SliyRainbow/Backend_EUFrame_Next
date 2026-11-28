package com.eypasoft.euframe.commerce.evaluation.adapter.in.web;

import com.eypasoft.euframe.commerce.evaluation.adapter.in.web.dto.MyEvaluationResponse;
import com.eypasoft.euframe.commerce.evaluation.application.BuyerEvaluationService;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationImages;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 买家的评价入口：挂在订单下面，而不是商品下面。
 *
 * <p>路径里带着订单与订单行，服务端据此证明"买过"；请求体里没有商品 id，
 * 评的是哪件商品只从订单行取——客户端说的不算。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/orders/{orderId}")
@Validated
public class BuyerEvaluationController {

    private final BuyerEvaluationService evaluations;

    public BuyerEvaluationController(BuyerEvaluationService evaluations) {
        this.evaluations = evaluations;
    }

    /** 我在这张订单上写过的评价。 */
    @GetMapping(value = "/evaluations", produces = "application/json")
    public ApiData<List<MyEvaluationResponse>> mine(@PathVariable long orderId,
                                                   @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(evaluations.findForOrder(EvaluationWebSupport.requireLogin(user), orderId).stream()
                .map(MyEvaluationResponse::of)
                .toList());
    }

    @PostMapping(value = "/lines/{lineId}/evaluation", produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiData<MyEvaluationResponse> submit(@PathVariable long orderId, @PathVariable long lineId,
                                               @Valid @RequestBody SubmitEvaluationRequest request,
                                               @AuthenticationPrincipal AuthenticatedUser user) {
        ProductEvaluation saved = evaluations.submit(EvaluationWebSupport.requireLogin(user), orderId, lineId,
                request.toDraft());
        return new ApiData<>(MyEvaluationResponse.of(saved));
    }

    /**
     * 评价表单。这里的注解只挡明显越界的输入（省得它们进到领域层才报错）；
     * 地址形态、去重等真正的规则在 {@link EvaluationImages}。
     */
    record SubmitEvaluationRequest(
            @Min(1) @Max(5) int score,
            @Size(max = ProductEvaluation.CONTENT_MAX_LENGTH) String content,
            @Size(max = EvaluationImages.MAX_IMAGES)
            List<@Size(max = EvaluationImages.URL_MAX_LENGTH) String> imageUrls,
            boolean anonymous
    ) {
        BuyerEvaluationService.EvaluationDraft toDraft() {
            return new BuyerEvaluationService.EvaluationDraft(score, content,
                    imageUrls == null ? List.of() : imageUrls, anonymous);
        }
    }
}
