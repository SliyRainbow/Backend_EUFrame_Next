package com.eypasoft.euframe.commerce.aftersale.adapter.in.web;

import com.eypasoft.euframe.commerce.aftersale.application.BuyerAfterSaleService;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSaleEvidenceMediaPort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleDetail;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.domain.AfterSaleType;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Locale;

/**
 * 买家的售后：申请、撤回、申请平台介入、寄回退货，以及查看。
 *
 * <p>售后单归谁只从登录身份取（看它的订单是谁买的）；不存在与不是自己的都是 404。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce")
@Validated
public class AfterSaleController {

    private final BuyerAfterSaleService afterSales;

    public AfterSaleController(BuyerAfterSaleService afterSales) {
        this.afterSales = afterSales;
    }

    @GetMapping(value = "/claims", produces = "application/json")
    public ApiData<PageResult<AfterSaleView>> list(@RequestParam(defaultValue = "1") @Min(1) int page,
                                                  @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
                                                  @AuthenticationPrincipal AuthenticatedUser user) {
        // 页码对外 1 起、对内 0 起，与站内其它列表保持一致。
        return new ApiData<>(afterSales.listMine(
                AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), new PageWindow(page - 1, size)));
    }

    @GetMapping(value = "/claims/{afterSaleId}", produces = "application/json")
    public ApiData<AfterSaleDetail> get(@PathVariable long afterSaleId,
                                       @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(afterSales.get(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), afterSaleId));
    }

    /** 订单详情页据此显示这张单的售后进度。 */
    @GetMapping(value = "/orders/{orderId}/claims", produces = "application/json")
    public ApiData<List<AfterSaleView>> ofOrder(@PathVariable long orderId,
                                               @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(afterSales.ofOrder(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), orderId));
    }

    /** 申请售后。还没发货的只能仅退款；发了货、或确认收货后七天内，可以仅退款或退货退款。 */
    @PostMapping(value = "/claims", produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<AfterSaleView>> request(@Valid @RequestBody ApplyRequest request,
                                         @AuthenticationPrincipal AuthenticatedUser user) {
        var claim = afterSales.request(
                AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"),
                request.orderId(),
                parseType(request.type()),
                request.reason(),
                request.evidenceAssetIds());
        return ResponseEntity.created(URI.create("/api/v1/commerce/claims/" + claim.id()))
                .body(new ApiData<>(claim));
    }

    @PostMapping(value = "/claims/{afterSaleId}/withdraw", produces = "application/json")
    public ApiData<AfterSaleView> withdraw(@PathVariable long afterSaleId,
                                          @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(afterSales.withdraw(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), afterSaleId));
    }

    /** 不同意店主的拒绝，申请平台介入；请求体可选，兼容旧版空请求体。 */
    @PostMapping(value = "/claims/{afterSaleId}/escalate", produces = "application/json")
    public ApiData<AfterSaleView> escalate(@PathVariable long afterSaleId,
                                          @Valid @RequestBody(required = false) EscalateRequest request,
                                          @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(afterSales.escalate(
                AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"),
                afterSaleId,
                request == null ? null : request.effectiveNote(),
                request == null ? null : request.evidenceAssetIds()));
    }

    /** 寄回退货：登记承运商与运单号。 */
    @PostMapping(value = "/claims/{afterSaleId}/shipment", produces = "application/json")
    public ApiData<AfterSaleView> shipReturn(@PathVariable long afterSaleId,
                                            @Valid @RequestBody ReturnShipmentRequest request,
                                            @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(afterSales.shipReturn(
                AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), afterSaleId, request.carrier(),
                request.trackingNo()));
    }

    private static AfterSaleType parseType(String type) {
        try {
            return AfterSaleType.valueOf(type.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.after_sale.invalid_type", "售后类型无效");
        }
    }
    /** 格式层的校验（非空、长度、最多 6 张凭证）；能不能申请、能申请哪一种是 {@link AfterSale} 的规则。 */
    record ApplyRequest(@NotNull Long orderId,
                        @NotBlank @Size(max = 24) String type,
                        @NotBlank @Size(max = AfterSale.TEXT_MAX_LENGTH) String reason,
                        @Size(max = AfterSaleEvidenceMediaPort.MAX_EVIDENCE_PER_EVENT)
                        List<@NotNull @Min(1) Long> evidenceAssetIds) {
        ApplyRequest(Long orderId, String type, String reason) {
            this(orderId, type, reason, null);
        }
    }

    /** 申请平台介入时的可选申诉说明与补充凭证（支持 rebuttalNote 或 reason 字段，且整段请求体可省略）。 */
    record EscalateRequest(@Size(max = AfterSale.TEXT_MAX_LENGTH) String rebuttalNote,
                           @Size(max = AfterSale.TEXT_MAX_LENGTH) String reason,
                           @Size(max = AfterSaleEvidenceMediaPort.MAX_EVIDENCE_PER_EVENT)
                           List<@NotNull @Min(1) Long> evidenceAssetIds) {
        String effectiveNote() {
            if (rebuttalNote != null && !rebuttalNote.isBlank()) {
                return rebuttalNote;
            }
            return reason;
        }
    }

    record ReturnShipmentRequest(@NotBlank @Size(max = 40) String carrier,
                                 @NotBlank @Size(max = 60) String trackingNo) { }
}
