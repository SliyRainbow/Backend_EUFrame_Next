package com.eypasoft.euframe.commerce.order.adapter.in.web;

import com.eypasoft.euframe.common.model.OnlinePaymentChannel;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.order.application.CheckoutService;
import com.eypasoft.euframe.commerce.order.adapter.in.web.CheckoutRequest.Item;
import com.eypasoft.euframe.commerce.order.application.OrderLifecycleService;
import com.eypasoft.euframe.commerce.order.application.OrderPaymentService;
import com.eypasoft.euframe.commerce.order.application.OrderQueryService;
import com.eypasoft.euframe.commerce.order.application.OrderShippingService;
import com.eypasoft.euframe.commerce.payment.application.PaymentLaunchService;
import com.eypasoft.euframe.commerce.payment.application.PaymentService;
import com.eypasoft.euframe.commerce.shared.adapter.in.web.CommerceRateGuard;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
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

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

/**
 * 买家的订单：结算、支付、取消、查询。
 *
 * <p>订单归属只从登录身份取；不存在与无权访问在应用层都是 404，
 * 控制器不再分辨。</p>
 *
 * <p>幂等：{@code Idempotency-Key} 头是买家的「重试安全网」——网络重试、双击
 * 带着同一个键重提，得到的是已建的那批订单，而不是第二张单。缺省时服务端生成，
 * 与 content 模块的约定一致。</p>
 */
@RestController
@RequestMapping("/api/v1/commerce/orders")
@Validated
public class OrderController {

    private static final Logger log = LoggerFactory.getLogger(OrderController.class);
    private final CheckoutService checkoutService;
    private final OrderPaymentService paymentService;
    private final PaymentService cashPaymentService;
    private final OrderLifecycleService lifecycleService;
    private final OrderShippingService shippingService;
    private final OrderQueryService queryService;
    private final CommerceRateGuard rateGuard;
    private final PaymentLaunchService paymentLaunchService;

    @Autowired
    public OrderController(CheckoutService checkoutService, OrderPaymentService paymentService,
                           PaymentService cashPaymentService, OrderLifecycleService lifecycleService,
                           OrderShippingService shippingService, OrderQueryService queryService,
                           CommerceRateGuard rateGuard, PaymentLaunchService paymentLaunchService) {
        this.checkoutService = checkoutService;
        this.paymentService = paymentService;
        this.cashPaymentService = cashPaymentService;
        this.lifecycleService = lifecycleService;
        this.shippingService = shippingService;
        this.queryService = queryService;
        this.rateGuard = rateGuard;
        this.paymentLaunchService = paymentLaunchService;
    }

    public OrderController(CheckoutService checkoutService, OrderPaymentService paymentService,
                           PaymentService cashPaymentService, OrderLifecycleService lifecycleService,
                           OrderShippingService shippingService, OrderQueryService queryService,
                           CommerceRateGuard rateGuard) {
        this(checkoutService, paymentService, cashPaymentService, lifecycleService, shippingService,
                queryService, rateGuard, null);
    }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<OrderView>> list(@RequestParam(defaultValue = "1") @Min(1) int page,
                                              @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
                                              @RequestParam(required = false) OrderStatus status,
                                              @RequestParam(required = false) @Size(max = 80) String keyword,
                                              @AuthenticationPrincipal AuthenticatedUser user) {
        // 页码对外 1 起、对内 0 起，与站内其它列表保持一致。
        return new ApiData<>(queryService.listMine(
                AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"),
                status, keyword, new PageWindow(page - 1, size)));
    }

    @GetMapping(value = "/{orderId}", produces = "application/json")
    public ApiData<OrderQueryService.OrderDetail> get(@PathVariable long orderId,
                                                     @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(queryService.getMine(AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), orderId));
    }

    /**
     * 结算报价：这次结算拆成哪几张单、每张的商品金额、运费与合计、能用什么付。与下单同一段定价，
     * 不扣库存、不建单；结算弹窗的金额从这里取。条目的写法与结算相同（items 与 cartItemIds 二选一）。
     */
    @PostMapping(value = "/quote", produces = "application/json")
    public ApiData<List<CheckoutService.OrderQuote>> quote(@Valid @RequestBody QuoteRequest request,
                                                          @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(checkoutService.quote(
                AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), CheckoutRequest.toItems(request.items()),
                request.cartItemIds()));
    }

    /** 支付。POINTS 立即结算；CASH 返回易支付 POST 表单，由买家跳去渠道完成支付。 */
    @PostMapping(value = "/{orderId}/pay", produces = "application/json")
    public ResponseEntity<ApiData<PayResponse>> pay(@PathVariable long orderId,
                                   @Valid @RequestBody PayRequest request,
                                   @AuthenticationPrincipal AuthenticatedUser user) {
        long buyerId = AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录");
        if (!"CASH".equalsIgnoreCase(request.method().trim())) {
            if (request.channel() != null) {
                throw new BusinessException(400, "commerce.payment.invalid_channel", "站内付款不接受在线支付渠道");
            }
            if (request.returnTarget() != null && !request.returnTarget().isBlank()) {
                throw new BusinessException(400, "commerce.payment.invalid_return_target", "站内付款不接受支付回跳地址");
            }
        }
        ApiData<PayResponse> result = switch (request.method().trim().toUpperCase(Locale.ROOT)) {
            // 积分与余额支付没有外部支付表单：扣款在站内即时完成
            case "POINTS" -> new ApiData<>(new PayResponse(paymentService.payWithPoints(buyerId, orderId), null, null));
            case "BALANCE" -> new ApiData<>(new PayResponse(paymentService.payWithBalance(buyerId, orderId), null, null));
            case "CASH" -> {
                // 每次都开一个新的支付链接，开之前还要向通道核实旧链接：与查单一样要限频
                rateGuard.beforeCashPayment(buyerId);
                var initiation = cashPaymentService.initiateCash(buyerId, orderId, request.channel(), request.returnTarget());
                String launchUrl = paymentLaunchService == null ? null : paymentLaunchService.issueLaunchUrl(initiation.payment());
                yield new ApiData<>(new PayResponse(initiation.order(), initiation.payment(), launchUrl));
            }
            default -> throw new BusinessException(400, "commerce.order.invalid_pay_method", "支付方式无效");
        };
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer").body(result);
    }

    /**
     * 合并在线现金支付：为同一买家的多笔待付款现金商城订单生成单个易支付表单与移动端一次性跳转链接。
     * 仅允许 CASH 支付方式，不适用于积分商品、内容通行证或装扮商城。
     */
    @PostMapping(value = "/pay/batch", produces = "application/json")
    public ResponseEntity<ApiData<PayBatchResponse>> payBatch(@Valid @RequestBody PayBatchRequest request,
                                                              @AuthenticationPrincipal AuthenticatedUser user) {
        long buyerId = AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录");
        if (request.method() != null && !request.method().isBlank()
                && !"CASH".equalsIgnoreCase(request.method().trim())) {
            throw new BusinessException(400, "commerce.payment.group_cash_only", "合并在线支付仅支持现金支付");
        }
        rateGuard.beforeCashPayment(buyerId);
        var initiation = cashPaymentService.initiateBatchCash(
                buyerId, request.orderIds(), request.channel(), request.returnTarget());
        String launchUrl = paymentLaunchService == null ? null : paymentLaunchService.issueLaunchUrl(initiation.payment());
        PayBatchResponse response = new PayBatchResponse(
                initiation.groupId(),
                initiation.outTradeNo(),
                initiation.totalAmount(),
                initiation.orderIds(),
                initiation.orders(),
                initiation.payment(),
                launchUrl);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer").body(new ApiData<>(response));
    }

    /** 主动补单：买家点「我已支付」时向渠道查单结算。通知丢失/本地开发的兜底。 */
    @PostMapping(value = "/{orderId}/payment/sync", produces = "application/json")
    public ApiData<OrderView> syncPayment(@PathVariable long orderId,
                                         @AuthenticationPrincipal AuthenticatedUser user) {
        long buyerId = AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录");
        rateGuard.beforeChannelQuery(buyerId);
        OrderView order = cashPaymentService.syncCashPayment(buyerId, orderId);
        log.info("epay order sync completed orderId={} status={}", order.id(), order.status());
        return new ApiData<>(order);
    }

    /** 取消待付款订单。仅当订单已发起过未关闭的现金支付单时，内部才会向通道核实支付状态。 */
    @PostMapping(value = "/{orderId}/cancel", produces = "application/json")
    public ApiData<OrderView> cancel(@PathVariable long orderId,
                                    @AuthenticationPrincipal AuthenticatedUser user) {
        long buyerId = AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录");
        return new ApiData<>(lifecycleService.cancelByBuyer(buyerId, orderId));
    }

    /** 确认收货：实物订单的终点。超过确认期限时系统会代为确认。 */
    @PostMapping(value = "/{orderId}/receipt", produces = "application/json")
    public ApiData<OrderView> confirmReceipt(@PathVariable long orderId,
                                            @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(shippingService.confirmReceiptByBuyer(
                AuthenticatedPrincipals.requireUserId(user, "commerce.order.login_required", "请先登录"), orderId));
    }
    record QuoteRequest(List<@NotNull @Valid Item> items, List<@NotNull Long> cartItemIds) { }

    record PayRequest(@NotNull String method, OnlinePaymentChannel channel, String returnTarget) { }

    record PayBatchRequest(@NotEmpty @Size(max = 50) List<@NotNull Long> orderIds,
                           String method,
                           @NotNull OnlinePaymentChannel channel,
                           String returnTarget) { }

    /**
     * 支付响应。{@code payment} 与 {@code launchUrl} 仅现金支付有值（易支付 POST 表单与移动端系统浏览器一次性跳转地址）；
     * 积分与余额支付在站内即时结算，均为 null。
     */
    record PayResponse(OrderView order, com.eypasoft.euframe.commerce.payment.application.PaymentForm payment, String launchUrl) { }

    /** Combined cash payment group initiation response. */
    record PayBatchResponse(long groupId,
                            String outTradeNo,
                            BigDecimal totalAmount,
                            List<Long> orderIds,
                            List<OrderView> orders,
                            com.eypasoft.euframe.commerce.payment.application.PaymentForm payment,
                            String launchUrl) { }
}
