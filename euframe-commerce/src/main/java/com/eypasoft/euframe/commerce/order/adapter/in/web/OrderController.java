package com.eypasoft.euframe.commerce.order.adapter.in.web;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.order.application.CheckoutService;
import com.eypasoft.euframe.commerce.order.application.OrderLifecycleService;
import com.eypasoft.euframe.commerce.order.application.OrderPaymentService;
import com.eypasoft.euframe.commerce.order.application.OrderQueryService;
import com.eypasoft.euframe.commerce.order.application.OrderShippingService;
import com.eypasoft.euframe.commerce.payment.application.PaymentService;
import com.eypasoft.euframe.commerce.shared.adapter.in.web.CommerceRateGuard;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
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
@RequestMapping("/api/commerce/orders")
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

    public OrderController(CheckoutService checkoutService, OrderPaymentService paymentService,
                           PaymentService cashPaymentService, OrderLifecycleService lifecycleService,
                           OrderShippingService shippingService, OrderQueryService queryService,
                           CommerceRateGuard rateGuard) {
        this.checkoutService = checkoutService;
        this.paymentService = paymentService;
        this.cashPaymentService = cashPaymentService;
        this.lifecycleService = lifecycleService;
        this.shippingService = shippingService;
        this.queryService = queryService;
        this.rateGuard = rateGuard;
    }

    @GetMapping
    public Result<PageResult<OrderView>> list(@RequestParam(defaultValue = "1") @Min(1) int page,
                                              @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
                                              @RequestParam(required = false) OrderStatus status,
                                              @AuthenticationPrincipal AuthenticatedUser user) {
        // 页码对外 1 起、对内 0 起，与站内其它列表保持一致。
        return Result.success(queryService.listMine(requireLogin(user), status, new PageWindow(page - 1, size)));
    }

    @GetMapping("/{orderId}")
    public Result<OrderQueryService.OrderDetail> get(@PathVariable long orderId,
                                                     @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(queryService.getMine(requireLogin(user), orderId));
    }

    /**
     * 结算。items 与 cartItemIds 二选一，都空是 400。
     *
     * <p>{@code addressId} 不传则取默认地址。</p>
     */
    @PostMapping
    public Result<List<OrderView>> checkout(
            @Valid @RequestBody CheckoutRequest request,
            @RequestHeader(name = "Idempotency-Key", required = false) @Size(max = 80) String idempotencyKey,
            @AuthenticationPrincipal AuthenticatedUser user) {
        long buyerId = requireLogin(user);
        rateGuard.beforeCheckout(buyerId);
        return Result.success(checkoutService.checkout(buyerId, toItems(request.items()), request.cartItemIds(),
                request.addressId(),
                // 客户端没给键时服务端生成一个：重试安全网不该依赖客户端一定会带
                idempotencyKey == null || idempotencyKey.isBlank()
                        ? java.util.UUID.randomUUID().toString() : idempotencyKey,
                request.confirmedTotals() == null ? null : request.confirmedTotals().stream()
                        .map(total -> new CheckoutService.ConfirmedTotal(total.merchantId(), total.totalAmount(),
                                total.totalPoints()))
                        .toList()));
    }

    /**
     * 结算报价：这次结算拆成哪几张单、每张的商品金额、运费与合计、能用什么付。与下单同一段定价，
     * 不扣库存、不建单；结算弹窗的金额从这里取。条目的写法与结算相同（items 与 cartItemIds 二选一）。
     */
    @PostMapping("/quote")
    public Result<List<CheckoutService.OrderQuote>> quote(@Valid @RequestBody QuoteRequest request,
                                                          @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(checkoutService.quote(requireLogin(user), toItems(request.items()),
                request.cartItemIds()));
    }

    /** 支付。POINTS 立即结算；CASH 返回易支付跳转 URL，由买家跳去渠道完成支付。 */
    @PostMapping("/{orderId}/pay")
    public Result<PayResponse> pay(@PathVariable long orderId,
                                   @Valid @RequestBody PayRequest request,
                                   @AuthenticationPrincipal AuthenticatedUser user) {
        long buyerId = requireLogin(user);
        return switch (request.method() == null ? "" : request.method().trim().toUpperCase(Locale.ROOT)) {
            // 积分与余额支付没有跳转 URL：扣款在站内即时完成
            case "POINTS" -> Result.success(new PayResponse(paymentService.payWithPoints(buyerId, orderId), null));
            case "BALANCE" -> Result.success(new PayResponse(paymentService.payWithBalance(buyerId, orderId), null));
            case "CASH" -> {
                // 每次都开一个新的支付链接，开之前还要向通道核实旧链接：与查单一样要限频
                rateGuard.beforeCashPayment(buyerId);
                var initiation = cashPaymentService.initiateCash(buyerId, orderId);
                yield Result.success(new PayResponse(initiation.order(), initiation.payUrl()));
            }
            default -> throw new BusinessException(400, "commerce.order.invalid_pay_method", "支付方式无效");
        };
    }

    /** 主动补单：买家点「我已支付」时向渠道查单结算。通知丢失/本地开发的兜底。 */
    @PostMapping("/{orderId}/sync-payment")
    public Result<OrderView> syncPayment(@PathVariable long orderId,
                                         @AuthenticationPrincipal AuthenticatedUser user) {
        long buyerId = requireLogin(user);
        rateGuard.beforeChannelQuery(buyerId);
        OrderView order = cashPaymentService.syncCashPayment(buyerId, orderId);
        log.info("epay order sync completed orderId={} status={}", order.id(), order.status());
        return Result.success(order);
    }

    /** 取消待付款订单。发起过现金支付的，取消前会先向通道查一次单，所以与补单共用限流。 */
    @PostMapping("/{orderId}/cancel")
    public Result<OrderView> cancel(@PathVariable long orderId,
                                    @AuthenticationPrincipal AuthenticatedUser user) {
        long buyerId = requireLogin(user);
        rateGuard.beforeChannelQuery(buyerId);
        return Result.success(lifecycleService.cancelByBuyer(buyerId, orderId));
    }

    /** 确认收货：实物订单的终点。超过确认期限时系统会代为确认。 */
    @PostMapping("/{orderId}/confirm-receipt")
    public Result<OrderView> confirmReceipt(@PathVariable long orderId,
                                            @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(shippingService.confirmReceiptByBuyer(requireLogin(user), orderId));
    }

    private static List<CheckoutService.Item> toItems(List<CheckoutItem> items) {
        return items == null ? null : items.stream()
                .map(item -> new CheckoutService.Item(item.skuId(), item.quantity()))
                .toList();
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.order.login_required", "请先登录");
        }
        return user.getId();
    }

    /**
     * @param confirmedTotals 结算弹窗里确认过的每张单合计（报价的 totalAmount / totalPoints），下单时与重新定价的结果核对；
     *                        不传则不核对
     */
    record CheckoutRequest(List<@Valid CheckoutItem> items, List<@NotNull Long> cartItemIds, Long addressId,
                           @Size(max = CheckoutService.MAX_LINES_PER_CHECKOUT) List<@Valid ConfirmedTotalRequest> confirmedTotals) { }

    record ConfirmedTotalRequest(@NotNull Long merchantId, @NotNull BigDecimal totalAmount, long totalPoints) { }

    record QuoteRequest(List<@Valid CheckoutItem> items, List<@NotNull Long> cartItemIds) { }

    record CheckoutItem(@NotNull Long skuId, @Min(1) int quantity) { }

    record PayRequest(String method) { }

    /**
     * 支付响应。{@code payUrl} 仅现金支付有值（易支付跳转链接）；
     * 积分支付在站内即时结算，为 null。
     */
    record PayResponse(OrderView order, String payUrl) { }
}
