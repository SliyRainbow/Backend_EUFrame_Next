package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.commerce.application.port.in.AfterSaleDetail;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.application.port.in.ArbitrateAfterSaleUseCase;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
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
 * 售后裁定台：买家申请平台介入的售后由这里裁定，退款失败的由这里重新发起。
 *
 * <p>只依赖 commerce 的入站端口——admin 是 BFF。裁定会动买家与店铺的钱，限 ADMIN；
 * 方法级 {@code @PreAuthorize} 与 SecurityConfig 的 URL 规则是双保险。</p>
 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/v1/admin/commerce/claims")
@Validated
public class AdminAfterSaleController {

    private final ArbitrateAfterSaleUseCase afterSales;

    public AdminAfterSaleController(ArbitrateAfterSaleUseCase afterSales) {
        this.afterSales = afterSales;
    }

    /** status 不传即全部；等平台裁定的是 ESCALATED。 */
    @GetMapping(produces = "application/json")
    public ApiData<PageResult<AfterSaleView>> list(
            @RequestParam(required = false) @Size(max = 24) String status,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        // 页码对外 1 起、对内 0 起，与站内其它后台列表保持一致。
        return new ApiData<>(afterSales.list(parseStatus(status), new PageWindow(page - 1, size)));
    }

    @GetMapping(value = "/{afterSaleId}", produces = "application/json")
    public ApiData<AfterSaleDetail> get(@PathVariable long afterSaleId) {
        return new ApiData<>(afterSales.get(afterSaleId));
    }

    /** 支持买家：与店主同意同一条路。说明可以不写。 */
    @PostMapping(value = "/{afterSaleId}/uphold", produces = "application/json")
    public ApiData<AfterSaleView> uphold(@PathVariable long afterSaleId,
                                        @Valid @RequestBody(required = false) NoteRequest request,
                                        @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(afterSales.uphold(afterSaleId, AuthenticatedPrincipals.requireUserId(admin, "commerce.after_sale.login_required", "请先登录"),
                request == null ? null : request.note()));
    }

    /** 驳回：售后关闭，理由写给买家。 */
    @PostMapping(value = "/{afterSaleId}/deny", produces = "application/json")
    public ApiData<AfterSaleView> deny(@PathVariable long afterSaleId,
                                      @Valid @RequestBody ReasonRequest request,
                                      @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(afterSales.deny(afterSaleId,
                AuthenticatedPrincipals.requireUserId(admin, "commerce.after_sale.login_required", "请先登录"), request.note()));
    }

    /** 退款没退成（通道拒绝、未配置）：修好原因后重新发起。 */
    @PostMapping(value = "/{afterSaleId}/refund/retry", produces = "application/json")
    public ApiData<AfterSaleView> retryRefund(@PathVariable long afterSaleId,
                                             @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(afterSales.retryRefund(afterSaleId, AuthenticatedPrincipals.requireUserId(admin, "commerce.after_sale.login_required", "请先登录")));
    }

    private static AfterSaleStatus parseStatus(String status) {
        if (status == null || status.isBlank()) return null;
        try {
            return AfterSaleStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.after_sale.invalid_status", "售后状态无效");
        }
    }
    record NoteRequest(@Size(max = 500) String note) { }

    record ReasonRequest(@NotBlank @Size(max = 500) String note) { }
}
