package com.eypasoft.euframe.commerce.payment.adapter.in.web;

import com.eypasoft.euframe.common.model.OnlinePaymentChannel;

import com.eypasoft.euframe.commerce.payment.application.PaymentService;
import com.eypasoft.euframe.commerce.payment.application.WalletRechargeService;
import com.eypasoft.euframe.commerce.payment.domain.WalletRecharge;
import com.eypasoft.euframe.commerce.shared.adapter.in.web.CommerceRateGuard;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.CacheControl;
import org.springframework.util.MultiValueMap;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 支付通道通知及买家余额充值入口。
 *
 * <p>易支付通知支持 GET 与 POST，不要求登录及浏览器 CSRF 头；由支付服务校验商户、签名和金额，
 * 以纯文本 success 或 fail 应答。充值操作继续使用买家会话授权。</p>
 */
@RestController
@Validated
public class PaymentController {

    private static final Logger log = LoggerFactory.getLogger(PaymentController.class);
    private final PaymentService paymentService;
    private final WalletRechargeService rechargeService;
    private final CommerceRateGuard rateGuard;

    public PaymentController(PaymentService paymentService, WalletRechargeService rechargeService,
                             CommerceRateGuard rateGuard) {
        this.paymentService = paymentService;
        this.rechargeService = rechargeService;
        this.rateGuard = rateGuard;
    }

    @GetMapping("/api/commerce/payments/epay/notify")
    public ResponseEntity<String> notifyGet(@RequestParam MultiValueMap<String, String> params) {
        return answer(params);
    }

    @PostMapping("/api/commerce/payments/epay/notify")
    public ResponseEntity<String> notifyPost(@RequestParam MultiValueMap<String, String> params) {
        return answer(params);
    }

    private ResponseEntity<String> answer(MultiValueMap<String, String> params) {
        // Duplicate signed fields must never be collapsed differently by an intermediary and this application.
        boolean validShape = params.size() <= 32 && params.entrySet().stream().allMatch(entry ->
                entry.getKey().length() <= 64 && entry.getValue().size() == 1 && entry.getValue().getFirst() != null
                        && entry.getValue().getFirst().length() <= 2048);
        String answer = validShape ? paymentService.handleNotify(params.toSingleValueMap()) : "fail";
        // 落账事务已经提交；不记录签名、密钥或原始通知。
        log.info("epay notify completed accepted={}", "success".equals(answer));
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_PLAIN).cacheControl(CacheControl.noStore())
                .body(answer);
    }

    @GetMapping(value = "/api/v1/commerce/payments/channels", produces = "application/json")
    public ResponseEntity<ApiData<java.util.List<OnlinePaymentChannel>>> channels() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new ApiData<>(paymentService.availableChannels()));
    }

    /** 发起余额充值。登录即可（/api/v1/commerce/** 已覆盖），金额合法性在服务层校验。 */
    @PostMapping(value = "/api/v1/commerce/payments/recharges", produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<WalletRechargeService.RechargeInitiation>> initiateRecharge(
            @Valid @RequestBody RechargeRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        long userId = requireLogin(user);
        rateGuard.beforeRecharge(userId);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer")
                .body(new ApiData<>(rechargeService.initiate(userId, request.amount(), request.channel())));
    }

    /** 充值补单：买家在钱包页点「我已充值」时向渠道查单入账。 */
    @PostMapping(value = "/api/v1/commerce/payments/recharges/{payNo}/sync", produces = "application/json")
    public ApiData<RechargeResponse> syncRecharge(@PathVariable @Size(max = 40) String payNo,
                                               @AuthenticationPrincipal AuthenticatedUser user) {
        long userId = requireLogin(user);
        rateGuard.beforeChannelQuery(userId);
        WalletRecharge recharge = rechargeService.syncRecharge(userId, payNo);
        log.info("epay recharge sync completed payNo={} status={}", recharge.payNo(), recharge.status());
        return new ApiData<>(RechargeResponse.of(recharge));
    }

    /** 仅暴露买家确认所需字段；领域方法不是 JavaBean getter，不能直接用作 JSON 合同。 */
    public record RechargeResponse(String payNo, String status, String amount, Instant paidAt) {
        static RechargeResponse of(WalletRecharge recharge) {
            return new RechargeResponse(recharge.payNo(), recharge.status().name(),
                    recharge.amount().toPlainString(), recharge.paidAt());
        }
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.payment.login_required", "请先登录");
        }
        return user.getId();
    }

    record RechargeRequest(@NotNull BigDecimal amount, @NotNull OnlinePaymentChannel channel) { }
}
