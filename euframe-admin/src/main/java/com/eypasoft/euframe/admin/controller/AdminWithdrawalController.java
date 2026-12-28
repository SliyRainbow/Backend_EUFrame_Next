package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.commerce.application.port.in.ManageMerchantPayoutsUseCase.WithdrawalAdminView;
import com.eypasoft.euframe.commerce.application.port.in.ManageMerchantPayoutsUseCase.WithdrawalPayout;
import com.eypasoft.euframe.commerce.application.port.in.ManageMerchantPayoutsUseCase;
import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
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
 * 店铺提现的打款台：看排队与打款中的提现、认领并取收款账户去人工打款、登记打款流水号，或驳回。
 *
 * <p>只依赖 commerce 的入站端口——admin 是 BFF。动的是店铺的钱、看的是收款账户明文，限 ADMIN；
 * 方法级 {@code @PreAuthorize} 与 SecurityConfig 的 URL 规则是双保险。收款账户明文只在
 * {@code POST /payout} 里给（它同时认领这笔提现，所以不是 GET），且每次取用都记日志。</p>
 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/v1/admin/commerce/withdrawals")
@Validated
public class AdminWithdrawalController {

    private final ManageMerchantPayoutsUseCase payouts;

    public AdminWithdrawalController(ManageMerchantPayoutsUseCase payouts) {
        this.payouts = payouts;
    }

    /** 默认列排队等打款的，先申请的在前。 */
    @GetMapping(produces = "application/json")
    public ApiData<PageResult<WithdrawalAdminView>> list(
            @RequestParam(defaultValue = "REQUESTED") @Size(max = 16) String status,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(payouts.withdrawals(parseStatus(status), new PageWindow(page - 1, size)));
    }

    /** 开始打款：认领这笔提现（店主不能再撤回），并给出去打款要用的户名与完整账号。同一位管理员可以再取。 */
    @PostMapping(value = "/{withdrawalId}/payout", produces = "application/json")
    public ApiData<WithdrawalPayout> startPayout(@PathVariable long withdrawalId,
                                                @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(payouts.startPayout(withdrawalId, AuthenticatedPrincipals.requireUserId(admin, "commerce.withdrawal.login_required", "请先登录")));
    }

    /** 已经人工转账：登记打款流水号或备注。只有认领它的管理员能登记。 */
    @PostMapping(value = "/{withdrawalId}/paid", produces = "application/json")
    public ApiData<WithdrawalAdminView> markPaid(@PathVariable long withdrawalId,
                                                @Valid @RequestBody PaidRequest request,
                                                @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(payouts.markPaid(withdrawalId, AuthenticatedPrincipals.requireUserId(admin, "commerce.withdrawal.login_required", "请先登录"),
                request.paymentReference()));
    }

    /** 驳回：原因写给店主，钱回到可提现。已经开始打款的，只有认领它的管理员能驳回。 */
    @PostMapping(value = "/{withdrawalId}/reject", produces = "application/json")
    public ApiData<WithdrawalAdminView> reject(@PathVariable long withdrawalId,
                                              @Valid @RequestBody RejectRequest request,
                                              @AuthenticationPrincipal AuthenticatedUser admin) {
        return new ApiData<>(payouts.reject(withdrawalId, AuthenticatedPrincipals.requireUserId(admin, "commerce.withdrawal.login_required", "请先登录"),
                request.reason()));
    }
    private static WithdrawalStatus parseStatus(String status) {
        try {
            return WithdrawalStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.withdrawal.invalid_status", "提现状态无效");
        }
    }

    record PaidRequest(@NotBlank @Size(max = 100) String paymentReference) { }

    record RejectRequest(@NotBlank @Size(max = 300) String reason) { }
}
