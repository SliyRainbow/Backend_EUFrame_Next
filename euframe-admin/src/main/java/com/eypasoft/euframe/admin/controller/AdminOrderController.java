package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.application.port.in.ArbitrateAfterSaleUseCase;
import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.application.port.in.OverseeCashPaymentsUseCase;
import com.eypasoft.euframe.commerce.application.port.in.OverseeCashPaymentsUseCase.CashPaymentView;
import com.eypasoft.euframe.commerce.application.port.in.OverseeOrdersUseCase;
import com.eypasoft.euframe.commerce.application.port.in.OverseeOrdersUseCase.OrderEventView;
import com.eypasoft.euframe.commerce.application.port.in.RefundView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;

/**
 * 订单总览：全站订单、单张订单的状态变迁、现金支付、售后与退款，以及收到了钱却没入账、等着退回的款项。
 *
 * <p>只依赖 commerce 的入站端口——admin 是 BFF。订单、支付、售后分属三个子域（依赖方向是
 * 订单 ← 支付 ← 售后），详情页要几边的东西时在这里拼。订单里有买家的收货信息，限 ADMIN。</p>
 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/v1/admin/commerce/orders")
@Validated
public class AdminOrderController {

    private final OverseeOrdersUseCase orders;
    private final OverseeCashPaymentsUseCase payments;
    private final ArbitrateAfterSaleUseCase afterSales;

    public AdminOrderController(OverseeOrdersUseCase orders, OverseeCashPaymentsUseCase payments,
                                ArbitrateAfterSaleUseCase afterSales) {
        this.orders = orders;
        this.payments = payments;
        this.afterSales = afterSales;
    }

    /** 带了订单号就是精确查找（至多一张），否则按状态与店铺筛，都不传即全站订单。 */
    @GetMapping(produces = "application/json")
    public ApiData<PageResult<OrderView>> list(
            @RequestParam(required = false) @Size(max = 24) String status,
            @RequestParam(required = false) Long merchantId,
            @RequestParam(required = false) @Size(max = 40) String orderNo,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        // 页码对外 1 起、对内 0 起，与站内其它后台列表保持一致。
        PageWindow window = new PageWindow(page - 1, size);
        if (orderNo != null && !orderNo.isBlank()) {
            List<OrderView> found = orders.findByOrderNo(orderNo).stream().toList();
            return new ApiData<>(PageResult.of(found, window, found.size()));
        }
        return new ApiData<>(orders.list(parseStatus(status), merchantId, window));
    }

    /**
     * 收到了钱、但那时订单已不能再付的款项，先到的在前：这些钱必须退回买家。
     * 系统会自动退回；还留在这里的，是还没轮到、或自动退回没成功的（去退款核对台看）。
     */
    @GetMapping(value = "/refunds/pending", produces = "application/json")
    public ApiData<PageResult<CashPaymentView>> refundsDue(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(payments.refundsDue(new PageWindow(page - 1, size)));
    }

    @GetMapping(value = "/{orderId}", produces = "application/json")
    public ApiData<OrderDetail> get(@PathVariable long orderId) {
        return new ApiData<>(new OrderDetail(orders.get(orderId), orders.timeline(orderId),
                payments.paymentsOf(orderId), afterSales.ofOrder(orderId), afterSales.refundsOfOrder(orderId)));
    }

    private static OrderStatus parseStatus(String status) {
        if (status == null || status.isBlank()) return null;
        try {
            return OrderStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.order.invalid_status", "订单状态无效");
        }
    }

    /** 后台的订单详情：订单本身、状态变迁、开过的现金支付链接、售后与退款。 */
    public record OrderDetail(OrderView order, List<OrderEventView> timeline, List<CashPaymentView> payments,
                              List<AfterSaleView> afterSales, List<RefundView> refunds) { }
}
