package com.eypasoft.euframe.commerce.payment.adapter.in.web;

import com.eypasoft.euframe.common.model.OnlinePaymentChannel;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.payment.application.PaymentForm;
import com.eypasoft.euframe.commerce.payment.application.PaymentLaunchService;
import com.eypasoft.euframe.commerce.payment.application.PaymentService;
import com.eypasoft.euframe.commerce.payment.application.WalletRechargeService;
import com.eypasoft.euframe.commerce.payment.domain.WalletRecharge;
import com.eypasoft.euframe.commerce.shared.adapter.in.web.CommerceRateGuard;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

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
    private static final MediaType HTML_UTF8 = new MediaType("text", "html", StandardCharsets.UTF_8);
    private static final String EXPIRED_TICKET_HTML = """
            <!DOCTYPE html>
            <html lang="zh-CN">
            <head>
              <meta charset="UTF-8">
              <meta name="viewport" content="width=device-width, initial-scale=1.0">
              <meta name="referrer" content="no-referrer">
              <title>支付链接已失效</title>
            </head>
            <body>
              <p>该支付链接已使用或已过期，请返回应用重新发起支付。</p>
            </body>
            </html>
            """;

    private final PaymentService paymentService;
    private final WalletRechargeService rechargeService;
    private final CommerceRateGuard rateGuard;
    private final PaymentLaunchService paymentLaunchService;

    @Autowired
    public PaymentController(PaymentService paymentService, WalletRechargeService rechargeService,
                             CommerceRateGuard rateGuard, PaymentLaunchService paymentLaunchService) {
        this.paymentService = paymentService;
        this.rechargeService = rechargeService;
        this.rateGuard = rateGuard;
        this.paymentLaunchService = paymentLaunchService;
    }

    public PaymentController(PaymentService paymentService, WalletRechargeService rechargeService,
                             CommerceRateGuard rateGuard) {
        this(paymentService, rechargeService, rateGuard, null);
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
        long userId = AuthenticatedPrincipals.requireUserId(user, "commerce.payment.login_required", "请先登录");
        rateGuard.beforeRecharge(userId);
        var initiation = rechargeService.initiate(userId, request.amount(), request.channel(), request.returnTarget());
        String launchUrl = paymentLaunchService == null ? null : paymentLaunchService.issueLaunchUrl(initiation.payment());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer")
                .body(new ApiData<>(initiation.withLaunchUrl(launchUrl)));
    }

    /**
     * 移动端系统浏览器一次性支付跳转入口。
     *
     * <p>凭短期一次性票据兑换已签名的易支付 POST 表单并渲染自动提交页面；票据核销后立即失效，
     * 过期或重复访问统一返回 410 Gone。</p>
     */
    @GetMapping(value = "/api/v1/commerce/payments/launch/{ticket}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> launchPayment(@PathVariable @Size(max = 128) String ticket) {
        if (paymentLaunchService == null) {
            return goneLaunchResponse();
        }
        PaymentForm form = paymentLaunchService.consumeLaunchForm(ticket).orElse(null);
        if (form == null) {
            return goneLaunchResponse();
        }
        String nonce = paymentLaunchService.generateNonce();
        String html = paymentLaunchService.renderAutoSubmitHtml(form, nonce);
        String csp = "default-src 'none'; script-src 'nonce-" + nonce
                + "'; base-uri 'none'; frame-ancestors 'none'; form-action "
                + paymentLaunchService.formActionOrigin(form);
        return ResponseEntity.ok()
                .contentType(HTML_UTF8)
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", csp)
                .body(html);
    }

    private static ResponseEntity<String> goneLaunchResponse() {
        return ResponseEntity.status(HttpStatus.GONE)
                .contentType(HTML_UTF8)
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; base-uri 'none'; frame-ancestors 'none'")
                .body(EXPIRED_TICKET_HTML);
    }

    /** 充值补单：买家在钱包页点「我已充值」时向渠道查单入账。 */
    @PostMapping(value = "/api/v1/commerce/payments/recharges/{payNo}/sync", produces = "application/json")
    public ApiData<RechargeResponse> syncRecharge(@PathVariable @Size(max = 40) String payNo,
                                               @AuthenticationPrincipal AuthenticatedUser user) {
        long userId = AuthenticatedPrincipals.requireUserId(user, "commerce.payment.login_required", "请先登录");
        rateGuard.beforeChannelQuery(userId);
        WalletRecharge recharge = rechargeService.syncRecharge(userId, payNo);
        log.info("epay recharge sync completed payNo={} status={}", recharge.payNo(), recharge.status());
        return new ApiData<>(RechargeResponse.of(recharge));
    }

    /** 合并支付补单：买家点「我已支付」或从网关返回时向渠道查单并原子更新组内所有订单状态。 */
    @PostMapping(value = "/api/v1/commerce/payments/groups/{groupId}/sync", produces = "application/json")
    public ApiData<PaymentGroupSyncResponse> syncPaymentGroup(@PathVariable long groupId,
                                                              @AuthenticationPrincipal AuthenticatedUser user) {
        long buyerId = AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录");
        rateGuard.beforeChannelQuery(buyerId);
        PaymentService.PaymentGroupSyncResult result = paymentService.syncPaymentGroup(buyerId, groupId);
        log.info("epay payment group sync completed groupId={} status={}", result.groupId(), result.status());
        return new ApiData<>(PaymentGroupSyncResponse.of(result));
    }

    /** 仅暴露买家确认所需字段；领域方法不是 JavaBean getter，不能直接用作 JSON 合同。 */
    public record RechargeResponse(String payNo, String status, String amount, Instant paidAt) {
        static RechargeResponse of(WalletRecharge recharge) {
            return new RechargeResponse(recharge.payNo(), recharge.status().name(),
                    recharge.amount().toPlainString(), recharge.paidAt());
        }
    }

    /** Combined cash payment group sync response. */
    public record PaymentGroupSyncResponse(long groupId,
                                           String outTradeNo,
                                           String status,
                                           BigDecimal totalAmount,
                                           Instant paidAt,
                                           List<Long> orderIds,
                                           List<OrderView> orders) {
        static PaymentGroupSyncResponse of(PaymentService.PaymentGroupSyncResult result) {
            return new PaymentGroupSyncResponse(
                    result.groupId(),
                    result.outTradeNo(),
                    result.status().name(),
                    result.totalAmount(),
                    result.paidAt(),
                    result.orderIds(),
                    result.orders());
        }
    }
    record RechargeRequest(@NotNull BigDecimal amount, @NotNull OnlinePaymentChannel channel, String returnTarget) { }
}
