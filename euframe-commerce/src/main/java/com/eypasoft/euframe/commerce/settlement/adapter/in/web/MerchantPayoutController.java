package com.eypasoft.euframe.commerce.settlement.adapter.in.web;

import com.eypasoft.euframe.commerce.domain.PayoutMethod;
import com.eypasoft.euframe.commerce.settlement.application.MerchantPayoutService;
import com.eypasoft.euframe.commerce.settlement.application.MerchantPayoutService.PayoutAccountView;
import com.eypasoft.euframe.commerce.settlement.application.MerchantPayoutService.WithdrawalPolicy;
import com.eypasoft.euframe.commerce.settlement.application.MerchantPayoutService.WithdrawalView;
import com.eypasoft.euframe.commerce.settlement.domain.PayoutAccount;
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
 * 商户收款账户配置与结算资金提现 REST 控制器。
 *
 * <p>收款账户回传时统一做脱敏处理（户名仅保留首字符、账号仅保留末四位），完整账号加密存储后不再向客户端回显；
 * 首次绑定或修改收款账户必须携带当前账号登录密码完成二次核身，兼容官方网页与官方客户端原生表单并阻断第三方令牌越权篡改。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/merchant")
@Validated
public class MerchantPayoutController {

    private final MerchantPayoutService payouts;

    public MerchantPayoutController(MerchantPayoutService payouts) {
        this.payouts = payouts;
    }

    /** 查询本店当前收款账户脱敏摘要；尚未配置时 {@code data} 为 {@code null}。 */
    @GetMapping(value = "/payout", produces = "application/json")
    public ApiData<PayoutAccountView> account(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(payouts.account(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录")).orElse(null));
    }

    /** 校验当前登录密码并绑定或更新本店提现收款账户。 */
    @PutMapping(value = "/payout", produces = "application/json")
    public ApiData<PayoutAccountView> saveAccount(@Valid @RequestBody PayoutAccountRequest request,
                                                  @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(payouts.saveAccount(
                AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), request.toAccount(), request.currentPassword()));
    }

    /** 分页查询本店提现记录。 */
    @GetMapping(value = "/withdrawals", produces = "application/json")
    public ApiData<PageResult<WithdrawalView>> withdrawals(@RequestParam(defaultValue = "1") @Min(1) int page,
                                                           @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
                                                           @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(payouts.withdrawals(
                AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), new PageWindow(page - 1, size)));
    }

    /** 查询当前站点生效的提现规则（单笔最低限额）。 */
    @GetMapping(value = "/withdrawals/policy", produces = "application/json")
    public ApiData<WithdrawalPolicy> policy(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(payouts.policy(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录")));
    }

    /** 发起提现申请：金额须达到站点最低限额且不超过可提现余额，单店铺同时至多存在一笔待处理申请。 */
    @PostMapping(value = "/withdrawals", produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiData<WithdrawalView> requestWithdrawal(@Valid @RequestBody WithdrawalRequest request,
                                                     @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(payouts.requestWithdrawal(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), request.amount()));
    }

    /** 撤回平台尚未认领打款的提现申请。 */
    @PostMapping(value = "/withdrawals/{withdrawalId}/cancel", produces = "application/json")
    public ApiData<WithdrawalView> cancelWithdrawal(@PathVariable long withdrawalId,
                                                    @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(payouts.cancelWithdrawal(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), withdrawalId));
    }

    private static PayoutMethod parseMethod(String method) {
        try {
            return PayoutMethod.valueOf(method.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.payout.invalid_method", "收款方式无效");
        }
    }
    /** 收款账户变更请求载荷，业务规则由 {@link PayoutAccount} 进一步约束，并强制携带当前登录密码做二次核身。 */
    record PayoutAccountRequest(
            @NotBlank @Size(max = 16) String method,
            @NotBlank @Size(max = PayoutAccount.HOLDER_NAME_MAX_LENGTH) String holderName,
            @NotBlank @Size(max = PayoutAccount.ACCOUNT_NO_MAX_LENGTH) String accountNo,
            @Size(max = PayoutAccount.BANK_NAME_MAX_LENGTH) String bankName,
            @NotBlank(message = "请输入当前登录密码") @Size(max = 64, message = "密码长度不超过 64 位") String currentPassword
    ) {
        PayoutAccount toAccount() {
            return new PayoutAccount(parseMethod(method), holderName, accountNo, bankName);
        }
    }

    record WithdrawalRequest(@NotNull BigDecimal amount) { }
}
