package com.eypasoft.euframe.commerce.payment.adapter.in.web;

import com.eypasoft.euframe.commerce.payment.application.PaymentService;
import com.eypasoft.euframe.commerce.payment.application.WalletRechargeService;
import com.eypasoft.euframe.commerce.payment.domain.WalletRecharge;
import com.eypasoft.euframe.commerce.shared.adapter.in.web.CommerceRateGuard;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/**
 * 支付通道入口：易支付的服务端异步通知 + 余额充值的发起与补单。
 *
 * <p>notify（{@code /epay/notify}）permitAll（SecurityConfig 里单独开口）：
 * 渠道服务端调用不带任何登录态，安全性由报文签名保证，不由会话保证。
 * 此通知路径单独豁免浏览器 CSRF 请求头，由 PaymentService 校验商户、签名和金额后落账。
 * GET 与 POST 都收：协议两种都允许。应答是纯文本 {@code success}/{@code fail}——
 * 渠道只认这两个字，回别的它会一直重发。</p>
 *
 * <p>充值端点（{@code /wallet-recharge/**}）是买家操作，走 {@code /api/commerce/**}
 * 的既有登录覆盖，不需要额外开口。</p>
 */
@RestController
@RequestMapping("/api/commerce/payments")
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

    @GetMapping("/epay/notify")
    public ResponseEntity<String> notifyGet(@RequestParam Map<String, String> params) {
        return answer(params);
    }

    @PostMapping("/epay/notify")
    public ResponseEntity<String> notifyPost(@RequestParam Map<String, String> params) {
        return answer(params);
    }

    private ResponseEntity<String> answer(Map<String, String> params) {
        String answer = paymentService.handleNotify(params);
        // 落账事务已经提交；不记录签名、密钥或原始通知。
        log.info("epay notify completed accepted={}", "success".equals(answer));
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_PLAIN)
                .body(answer);
    }

    /** 发起余额充值。登录即可（/api/commerce/** 已覆盖），金额合法性在服务层校验。 */
    @PostMapping("/wallet-recharge")
    public Result<WalletRechargeService.RechargeInitiation> initiateRecharge(
            @Valid @RequestBody RechargeRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        long userId = requireLogin(user);
        rateGuard.beforeRecharge(userId);
        return Result.success(rechargeService.initiate(userId, request.amount()));
    }

    /** 充值补单：买家在钱包页点「我已充值」时向渠道查单入账。 */
    @PostMapping("/wallet-recharge/{payNo}/sync")
    public Result<RechargeResponse> syncRecharge(@PathVariable @Size(max = 40) String payNo,
                                               @AuthenticationPrincipal AuthenticatedUser user) {
        long userId = requireLogin(user);
        rateGuard.beforeChannelQuery(userId);
        WalletRecharge recharge = rechargeService.syncRecharge(userId, payNo);
        log.info("epay recharge sync completed payNo={} status={}", recharge.payNo(), recharge.status());
        return Result.success(RechargeResponse.of(recharge));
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

    record RechargeRequest(@NotNull BigDecimal amount) { }
}
