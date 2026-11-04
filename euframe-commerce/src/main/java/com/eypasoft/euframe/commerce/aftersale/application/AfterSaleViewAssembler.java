package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSaleStoragePort;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.RefundStoragePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.aftersale.domain.Refund;
import com.eypasoft.euframe.commerce.aftersale.domain.ReturnDestination;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleDetail;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleEventView;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.application.port.in.RefundView;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderStoragePort;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptStoragePort;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.common.model.PageResult;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 售后与退款到只读投影的组装。买家、店主、平台看的是同一份投影，各写一遍迟早分叉。
 *
 * <p>售后单不重复存订单号、店铺、付款方式与金额（订单里有，且不会变），组装时去订单取；
 * 列表页一次取齐本页涉及的订单、店铺与收款，不逐条查。</p>
 */
@Component
class AfterSaleViewAssembler {

    private final AfterSaleStoragePort afterSales;
    private final RefundStoragePort refunds;
    private final OrderStoragePort orders;
    private final PaymentAttemptStoragePort attempts;
    private final MerchantDirectory merchants;

    AfterSaleViewAssembler(AfterSaleStoragePort afterSales, RefundStoragePort refunds, OrderStoragePort orders,
                           PaymentAttemptStoragePort attempts, MerchantDirectory merchants) {
        this.afterSales = afterSales;
        this.refunds = refunds;
        this.orders = orders;
        this.attempts = attempts;
        this.merchants = merchants;
    }

    AfterSaleView view(AfterSale sale, ShopOrder order) {
        return toView(sale, order, merchants.summaryOf(order.merchantId()).orElse(null));
    }

    List<AfterSaleView> views(List<AfterSale> sales) {
        Map<Long, ShopOrder> ordersById = ordersOf(sales.stream().map(AfterSale::orderId).toList());
        Map<Long, MerchantSummary> shops = merchants.summariesOf(
                ordersById.values().stream().map(ShopOrder::merchantId).distinct().toList());
        return sales.stream().map(sale -> {
            ShopOrder order = requireOrder(ordersById, sale.orderId());
            return toView(sale, order, shops.get(order.merchantId()));
        }).toList();
    }

    PageResult<AfterSaleView> page(PageResult<AfterSale> page) {
        Map<Long, AfterSaleView> byId = views(page.content()).stream()
                .collect(Collectors.toMap(AfterSaleView::id, Function.identity()));
        return page.map(sale -> byId.get(sale.id()));
    }

    /** 详情：售后本身、每一步的留痕（先发生的在前）、发起过的退款（新的在前）。 */
    AfterSaleDetail detail(AfterSale sale, ShopOrder order) {
        List<AfterSaleEventView> timeline = afterSales.findEvents(sale.id()).stream()
                .map(event -> new AfterSaleEventView(event.from(), event.to(), event.actor().name(), event.actorId(),
                        event.note(), event.refundProgress(), event.createdAt()))
                .toList();
        return new AfterSaleDetail(view(sale, order), timeline, refundViews(refunds.findByAfterSale(sale.id())));
    }

    List<RefundView> refundViews(List<Refund> list) {
        Map<Long, ShopOrder> ordersById = ordersOf(list.stream().map(Refund::orderId).toList());
        Map<Long, PaymentAttempt> receipts = attempts.findAllByIds(
                        list.stream().map(Refund::paymentAttemptId).filter(Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(PaymentAttempt::id, Function.identity()));
        return list.stream().map(refund -> toView(refund, requireOrder(ordersById, refund.orderId()),
                refund.paymentAttemptId() == null ? null : receipts.get(refund.paymentAttemptId()))).toList();
    }

    PageResult<RefundView> refundPage(PageResult<Refund> page) {
        Map<Long, RefundView> byId = refundViews(page.content()).stream()
                .collect(Collectors.toMap(RefundView::id, Function.identity()));
        return page.map(refund -> byId.get(refund.id()));
    }

    RefundView refundView(Refund refund) {
        return refundViews(List.of(refund)).getFirst();
    }

    private Map<Long, ShopOrder> ordersOf(Collection<Long> orderIds) {
        if (orderIds.isEmpty()) return Map.of();
        return orders.findAllByIds(orderIds.stream().distinct().toList()).stream()
                .collect(Collectors.toMap(ShopOrder::id, Function.identity()));
    }

    /** 售后单与退款都有外键指向订单（ON DELETE RESTRICT），订单查不到只能是数据坏了。 */
    private static ShopOrder requireOrder(Map<Long, ShopOrder> ordersById, long orderId) {
        ShopOrder order = ordersById.get(orderId);
        if (order == null) throw new IllegalStateException("order disappeared under after-sale data: " + orderId);
        return order;
    }

    /** 整单原路退：积分付的退积分，余额与现金付的退钱。 */
    private static AfterSaleView toView(AfterSale sale, ShopOrder order, MerchantSummary shop) {
        boolean byPoints = order.paymentMethod() == PaymentMethod.POINTS;
        ReturnDestination returnTo = sale.returnDestination();
        return new AfterSaleView(
                sale.id(),
                order.id(),
                order.orderNo(),
                order.buyerUserId(),
                order.merchantId(),
                shop == null ? null : shop.displayName(),
                sale.type(),
                sale.status(),
                sale.reason(),
                sale.resolutionNote(),
                sale.dueAt(),
                returnTo == null ? null : returnTo.receiverName(),
                returnTo == null ? null : returnTo.receiverPhone(),
                returnTo == null ? null : returnTo.address(),
                sale.returnCarrier(),
                sale.returnTrackingNo(),
                sale.returnShippedAt(),
                order.paymentMethod(),
                byPoints ? null : order.totalAmount(),
                byPoints ? order.totalPoints() : 0L,
                sale.createdAt(),
                sale.closedAt());
    }

    private static RefundView toView(Refund refund, ShopOrder order, PaymentAttempt receipt) {
        return new RefundView(
                refund.id(),
                refund.refundNo(),
                order.id(),
                order.orderNo(),
                refund.afterSaleId(),
                receipt == null ? null : receipt.payNo(),
                receipt == null ? null : receipt.channelTradeNo(),
                refund.method(),
                refund.amount(),
                refund.points(),
                refund.status(),
                refund.failureReason(),
                refund.createdAt(),
                refund.finishedAt());
    }
}
