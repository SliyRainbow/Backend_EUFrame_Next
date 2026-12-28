package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.commerce.application.port.in.AdministerMerchantUseCase.MerchantAdminView;
import com.eypasoft.euframe.commerce.application.port.in.AdministerMerchantUseCase.MerchantEventView;
import com.eypasoft.euframe.commerce.application.port.in.AdministerMerchantUseCase.MerchantTierView;
import com.eypasoft.euframe.commerce.application.port.in.AdministerMerchantUseCase;
import com.eypasoft.euframe.commerce.application.port.in.ManageMerchantPayoutsUseCase.MerchantFundsView;
import com.eypasoft.euframe.commerce.application.port.in.ManageMerchantPayoutsUseCase;
import com.eypasoft.euframe.commerce.domain.MerchantStatus;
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

import java.util.List;
import java.util.Locale;

/**
 * 店铺处置台：查看店铺与它的钱、暂停、恢复、关店、调整抽成分级。
 *
 * <p>只依赖 commerce 的入站端口，不碰它的实现——admin 是 BFF。处置会收回或恢复经营能力、
 * 改变平台的抽成，属于授权类操作，限 ADMIN；方法级 {@code @PreAuthorize} 与 SecurityConfig
 * 的 URL 规则是双保险。</p>
 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/v1/admin/commerce/merchants")
@Validated
public class AdminMerchantController {

    private final AdministerMerchantUseCase merchants;
    private final ManageMerchantPayoutsUseCase payouts;

    public AdminMerchantController(AdministerMerchantUseCase merchants, ManageMerchantPayoutsUseCase payouts) {
        this.merchants = merchants;
        this.payouts = payouts;
    }

    /** status 不传或为空即全部店铺。 */
    @GetMapping(produces = "application/json")
    public ApiData<PageResult<MerchantAdminView>> list(
            @RequestParam(required = false) @Size(max = 16) String status,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        // 页码对外 1 起、对内 0 起，与站内其它后台列表保持一致。
        return new ApiData<>(merchants.list(parseStatus(status), new PageWindow(page - 1, size)));
    }

    @GetMapping(value = "/tiers", produces = "application/json")
    public ApiData<List<MerchantTierView>> tiers() {
        return new ApiData<>(merchants.tiers());
    }

    @GetMapping(value = "/{merchantId}", produces = "application/json")
    public ApiData<MerchantAdminView> get(@PathVariable long merchantId) {
        return new ApiData<>(merchants.get(merchantId));
    }

    @GetMapping(value = "/{merchantId}/events", produces = "application/json")
    public ApiData<List<MerchantEventView>> events(@PathVariable long merchantId) {
        return new ApiData<>(merchants.events(merchantId));
    }

    /** 店铺的钱：累计结算所得与抽成、还没结算的、提现中、已提现、可提现。 */
    @GetMapping(value = "/{merchantId}/funds", produces = "application/json")
    public ApiData<MerchantFundsView> funds(@PathVariable long merchantId) {
        return new ApiData<>(payouts.fundsOf(merchantId));
    }

    @PostMapping(value = "/{merchantId}/suspend", produces = "application/json")
    public ApiData<MerchantAdminView> suspend(@PathVariable long merchantId,
                                             @Valid @RequestBody ReasonRequest request,
                                             @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(merchants.suspend(merchantId,
                AuthenticatedPrincipals.requireUserId(admin, "commerce.merchant.login_required", "请先登录"), request.reason()));
    }

    @PostMapping(value = "/{merchantId}/reactivate", produces = "application/json")
    public ApiData<MerchantAdminView> reactivate(@PathVariable long merchantId,
                                                @Valid @RequestBody(required = false) NoteRequest request,
                                                @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(merchants.reactivate(merchantId, AuthenticatedPrincipals.requireUserId(admin, "commerce.merchant.login_required", "请先登录"),
                request == null ? null : request.reason()));
    }

    @PostMapping(value = "/{merchantId}/close", produces = "application/json")
    public ApiData<MerchantAdminView> close(@PathVariable long merchantId,
                                           @Valid @RequestBody ReasonRequest request,
                                           @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(merchants.close(merchantId,
                AuthenticatedPrincipals.requireUserId(admin, "commerce.merchant.login_required", "请先登录"), request.reason()));
    }

    @PostMapping(value = "/{merchantId}/tier", produces = "application/json")
    public ApiData<MerchantAdminView> changeTier(@PathVariable long merchantId,
                                                @Valid @RequestBody TierRequest request,
                                                @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(merchants.changeTier(merchantId,
                AuthenticatedPrincipals.requireUserId(admin, "commerce.merchant.login_required", "请先登录"), request.tierCode(),
                request.reason()));
    }

    private static MerchantStatus parseStatus(String status) {
        if (status == null || status.isBlank()) return null;
        try {
            return MerchantStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.merchant.invalid_status", "店铺状态无效");
        }
    }
    record ReasonRequest(@NotBlank @Size(max = 500) String reason) { }

    record NoteRequest(@Size(max = 500) String reason) { }

    record TierRequest(@NotBlank @Size(max = 32) String tierCode, @Size(max = 500) String reason) { }
}
