package com.eypasoft.euframe.commerce.settlement.adapter.in.web;

import com.eypasoft.euframe.commerce.domain.PayoutMethod;
import com.eypasoft.euframe.commerce.settlement.application.MerchantPayoutService.PayoutAccountView;
import com.eypasoft.euframe.commerce.settlement.application.MerchantPayoutService.WithdrawalPolicy;
import com.eypasoft.euframe.commerce.settlement.application.MerchantPayoutService.WithdrawalView;
import com.eypasoft.euframe.commerce.settlement.application.MerchantPayoutService;
import com.eypasoft.euframe.commerce.settlement.domain.PayoutAccount;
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
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * 店主的收款账户与提现。结算到手的钱在这里申请提现，由平台人工打款。
 *
 * <p>收款账户只回打码后的样子（户名露第一个字、账号露后四位）；完整账号写进去就不再回给前端。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/merchant")
@Validated
public class MerchantPayoutController {

    private final MerchantPayoutService payouts;

    public MerchantPayoutController(MerchantPayoutService payouts) {
        this.payouts = payouts;
    }

    /** 本店的收款账户；还没设时 data 为 null。 */
    @GetMapping(value = "/payout", produces = "application/json")
    public ApiData<PayoutAccountView> account(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(payouts.account(requireLogin(user)).orElse(null));
    }

    @PutMapping(value = "/payout", produces = "application/json")
    public ApiData<PayoutAccountView> saveAccount(@Valid @RequestBody PayoutAccountRequest request,
                                                 @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(payouts.saveAccount(requireLogin(user), request.toAccount()));
    }

    @GetMapping(value = "/withdrawals", produces = "application/json")
    public ApiData<PageResult<WithdrawalView>> withdrawals(@RequestParam(defaultValue = "1") @Min(1) int page,
                                                          @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
                                                          @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(payouts.withdrawals(requireLogin(user), new PageWindow(page - 1, size)));
    }

    /** 提现规则（单笔下限）：申请之前就告诉店主，而不是等提交被拒。 */
    @GetMapping(value = "/withdrawals/policy", produces = "application/json")
    public ApiData<WithdrawalPolicy> policy(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(payouts.policy(requireLogin(user)));
    }

    /** 申请提现：不低于站点设的下限、不超过可提现，同时只能有一笔在等平台处理。 */
    @PostMapping(value = "/withdrawals", produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiData<WithdrawalView> requestWithdrawal(@Valid @RequestBody WithdrawalRequest request,
                                                    @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(payouts.requestWithdrawal(requireLogin(user), request.amount()));
    }

    @PostMapping(value = "/withdrawals/{withdrawalId}/cancel", produces = "application/json")
    public ApiData<WithdrawalView> cancelWithdrawal(@PathVariable long withdrawalId,
                                                   @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(payouts.cancelWithdrawal(requireLogin(user), withdrawalId));
    }

    private static PayoutMethod parseMethod(String method) {
        try {
            return PayoutMethod.valueOf(method.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.payout.invalid_method", "收款方式无效");
        }
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.order.login_required", "请先登录");
        }
        return user.getId();
    }

    /** 格式层的校验（非空、长度）；账号怎样算有效、银行卡要开户行，是 {@link PayoutAccount} 的规则。 */
    record PayoutAccountRequest(
            @NotBlank @Size(max = 16) String method,
            @NotBlank @Size(max = PayoutAccount.HOLDER_NAME_MAX_LENGTH) String holderName,
            @NotBlank @Size(max = PayoutAccount.ACCOUNT_NO_MAX_LENGTH) String accountNo,
            @Size(max = PayoutAccount.BANK_NAME_MAX_LENGTH) String bankName
    ) {
        PayoutAccount toAccount() {
            return new PayoutAccount(parseMethod(method), holderName, accountNo, bankName);
        }
    }

    record WithdrawalRequest(@NotNull BigDecimal amount) { }
}
