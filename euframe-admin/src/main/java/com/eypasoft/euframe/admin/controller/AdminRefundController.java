package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.commerce.application.port.in.ArbitrateAfterSaleUseCase;
import com.eypasoft.euframe.commerce.application.port.in.RefundView;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.util.Locale;

/**
 * 退款核对台：没退成的、不知道退没退成的退款在这里处理，没能入账的现金也在这里手动退回。
 *
 * <p>结果不明的退款绝不自动重试——同一笔钱请求两次，通道未必拦得住。平台到通道后台按流水号核对之后，
 * 在这里记下结论。限 ADMIN。</p>
 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/v1/admin/commerce/refunds")
@Validated
public class AdminRefundController {

    private final ArbitrateAfterSaleUseCase afterSales;

    public AdminRefundController(ArbitrateAfterSaleUseCase afterSales) {
        this.afterSales = afterSales;
    }

    /** 默认列结果不明的（最要紧：钱可能已经退了，也可能没有）；FAILED 是没退成、钱没动的。 */
    @GetMapping(produces = "application/json")
    public ApiData<PageResult<RefundView>> list(
            @RequestParam(defaultValue = "UNKNOWN") @Size(max = 16) String status,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(afterSales.refunds(parseStatus(status), new PageWindow(page - 1, size)));
    }

    /** 记下人工核对的结论：refunded 为 true 是钱已退回（含在通道后台手工退掉的），false 是确实没退。 */
    @PostMapping(value = "/{refundId}/resolve", produces = "application/json")
    public ApiData<RefundView> resolve(@PathVariable long refundId,
                                      @Valid @RequestBody ResolveRequest request,
                                      @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(afterSales.resolveRefund(refundId, requireAdmin(admin),
                request.refunded(), request.note()));
    }

    /** 手动退回一笔没能入账的现金（系统自动退回失败、核对清楚之后）。 */
    @PostMapping(value = "/payments/{payNo}", produces = "application/json")
    public ApiData<RefundView> returnUnapplied(@PathVariable @Size(max = 64) String payNo,
                                              @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(afterSales.refundUnappliedCash(payNo, requireAdmin(admin)));
    }

    private static long requireAdmin(AuthenticatedUser admin) {
        if (admin == null || admin.getId() == null) {
            throw new BusinessException(401, "commerce.refund.login_required", "请先登录");
        }
        return admin.getId();
    }

    private static RefundStatus parseStatus(String status) {
        try {
            return RefundStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.refund.invalid_status", "退款状态无效");
        }
    }

    record ResolveRequest(@NotNull Boolean refunded, @NotBlank @Size(max = 200) String note) { }
}
