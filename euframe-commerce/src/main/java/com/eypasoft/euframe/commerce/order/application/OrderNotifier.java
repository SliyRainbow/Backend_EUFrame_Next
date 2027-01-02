package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort.Event;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort.OrderNotice;
import com.eypasoft.euframe.commerce.order.domain.OrderShipment;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 订单进展该告诉谁：付了款、完成了、有人申请售后或寄回退货告诉店主；发货、超时取消、系统代为确认、
 * 付款未入账或已退回、售后的答复与退款告诉买家。买家自己做的事（取消、确认收货、申请售后）不再通知买家自己。
 *
 * <p>收件人在这里算好（店主要按店铺查），投递交给 {@link OrderNotificationPort}——它在主事务提交之后才发，
 * 订单没落库就不会有通知，通知发不出去也不影响订单。</p>
 */
@Component
public class OrderNotifier {

    private final OrderNotificationPort notifications;
    private final MerchantPersistencePort merchants;

    public OrderNotifier(OrderNotificationPort notifications, MerchantPersistencePort merchants) {
        this.notifications = notifications;
        this.merchants = merchants;
    }

    /** 订单付清了（积分、余额或现金）：店主该发货了。 */
    public void paid(ShopOrder order) {
        toShopkeeper(order, Event.MERCHANT_ORDER_PAID);
    }

    /** 合并支付一次结清多张订单：按店铺去重批量查店主，并一次性批量投递通知。 */
    public void paidAll(Collection<ShopOrder> orders) {
        if (orders == null || orders.isEmpty()) {
            return;
        }
        List<ShopOrder> targets = new ArrayList<>(orders.size());
        Set<Long> merchantIds = new LinkedHashSet<>();
        for (ShopOrder order : orders) {
            if (order == null) {
                continue;
            }
            targets.add(order);
            merchantIds.add(order.merchantId());
        }
        if (targets.isEmpty()) {
            return;
        }
        Map<Long, Long> shopkeepersByMerchantId = new LinkedHashMap<>();
        for (Merchant merchant : merchants.findAllByIds(merchantIds)) {
            shopkeepersByMerchantId.putIfAbsent(merchant.id(), merchant.ownerUserId());
        }
        List<OrderNotice> notices = new ArrayList<>(targets.size());
        for (ShopOrder order : targets) {
            Long shopkeeper = shopkeepersByMerchantId.get(order.merchantId());
            if (shopkeeper != null) {
                notices.add(new OrderNotice(shopkeeper, order.id(), order.orderNo(),
                        Event.MERCHANT_ORDER_PAID, Map.of(), dedupeKey(order, Event.MERCHANT_ORDER_PAID)));
            }
        }
        if (!notices.isEmpty()) {
            notifications.publishAll(notices);
        }
    }

    /** 发货了：告诉买家承运商与运单号。 */
    public void shipped(ShopOrder order) {
        OrderShipment shipment = order.shipment();
        publish(order.buyerUserId(), order, Event.ORDER_SHIPPED,
                Map.of("carrier", shipment.carrier(), "trackingNo", shipment.trackingNo()));
    }

    /** 买家确认了收货。 */
    public void receiptConfirmed(ShopOrder order) {
        toShopkeeper(order, Event.MERCHANT_ORDER_COMPLETED);
    }

    /** 超过确认期限、系统代为确认收货：买家与店主都该知道。 */
    public void receiptAutoConfirmed(ShopOrder order) {
        publish(order.buyerUserId(), order, Event.ORDER_AUTO_CONFIRMED, Map.of());
        toShopkeeper(order, Event.MERCHANT_ORDER_COMPLETED);
    }

    /** 超时未支付，系统取消了订单。 */
    public void timeoutCancelled(ShopOrder order) {
        publish(order.buyerUserId(), order, Event.ORDER_TIMEOUT_CANCELLED, Map.of());
    }

    /**
     * 收到一笔付款，但那时订单已不能再付：告诉买家这笔钱没有入账、会退回。
     * 同一张单可能有几笔这样的钱，按渠道流水号各通知一次。
     */
    public void paymentUnapplied(ShopOrder order, BigDecimal amount, String tradeNo) {
        notifications.publish(new OrderNotice(order.buyerUserId(), order.id(), order.orderNo(),
                Event.ORDER_PAYMENT_UNAPPLIED, Map.of("amount", amount.toPlainString(), "tradeNo", tradeNo),
                dedupeKey(order, Event.ORDER_PAYMENT_UNAPPLIED) + ":" + tradeNo));
    }

    /** 合并支付未能入账时批量通知所有涉及订单的买家。 */
    public void paymentUnappliedAll(Collection<ShopOrder> orders, BigDecimal amount, String tradeNo) {
        if (orders == null || orders.isEmpty()) {
            return;
        }
        Map<String, String> details = Map.of("amount", amount.toPlainString(), "tradeNo", tradeNo);
        List<OrderNotice> notices = new ArrayList<>(orders.size());
        for (ShopOrder order : orders) {
            if (order == null) {
                continue;
            }
            notices.add(new OrderNotice(order.buyerUserId(), order.id(), order.orderNo(),
                    Event.ORDER_PAYMENT_UNAPPLIED, details,
                    dedupeKey(order, Event.ORDER_PAYMENT_UNAPPLIED) + ":" + tradeNo));
        }
        if (!notices.isEmpty()) {
            notifications.publishAll(notices);
        }
    }

    /** 没能入账的那笔付款已退回（按退款单号各通知一次）。 */
    public void paymentReturned(ShopOrder order, BigDecimal amount, String refundNo) {
        notifications.publish(new OrderNotice(order.buyerUserId(), order.id(), order.orderNo(),
                Event.ORDER_PAYMENT_RETURNED, Map.of("amount", amount.toPlainString()),
                dedupeKey(order, Event.ORDER_PAYMENT_RETURNED) + ":" + refundNo));
    }

    // ------------------------------------------------------------------
    // 售后。一张单可能有几次售后，按售后单各通知一次
    // ------------------------------------------------------------------

    /** 买家申请了售后：店主该答复了。 */
    public void afterSaleRequested(ShopOrder order, long afterSaleId) {
        toShopkeeper(order, Event.MERCHANT_AFTER_SALE_REQUESTED, Map.of(), afterSaleId);
    }

    /** 买家寄回了退货：店主收到后要确认。 */
    public void returnShipped(ShopOrder order, long afterSaleId, String carrier, String trackingNo) {
        toShopkeeper(order, Event.MERCHANT_AFTER_SALE_RETURN_SHIPPED,
                Map.of("carrier", carrier, "trackingNo", trackingNo), afterSaleId);
    }

    /** 退货退款获得同意：买家该把货寄回了。 */
    public void afterSaleApproved(ShopOrder order, long afterSaleId) {
        toBuyer(order, Event.AFTER_SALE_APPROVED, Map.of(), afterSaleId);
    }

    /** 店主拒绝：告诉买家原因，买家可以申请平台介入。 */
    public void afterSaleRejected(ShopOrder order, long afterSaleId, String note) {
        toBuyer(order, Event.AFTER_SALE_REJECTED, Map.of("note", note), afterSaleId);
    }

    /** 售后关闭：平台驳回、逾期没申请介入或没寄回。 */
    public void afterSaleClosed(ShopOrder order, long afterSaleId, String note) {
        toBuyer(order, Event.AFTER_SALE_CLOSED, note == null ? Map.of() : Map.of("note", note), afterSaleId);
    }

    /** 售后退款已原路退回：现金与余额说金额，积分说积分。 */
    public void refunded(ShopOrder order, long afterSaleId, BigDecimal amount, Long points) {
        toBuyer(order, Event.ORDER_REFUNDED, amount != null ? Map.of("amount", amount.toPlainString())
                : Map.of("points", String.valueOf(points)), afterSaleId);
    }

    private void toBuyer(ShopOrder order, Event event, Map<String, String> details, long afterSaleId) {
        notifications.publish(new OrderNotice(order.buyerUserId(), order.id(), order.orderNo(), event,
                withAfterSale(details, afterSaleId), dedupeKey(order, event) + ":" + afterSaleId));
    }

    private void toShopkeeper(ShopOrder order, Event event) {
        Long shopkeeper = shopkeeperOf(order);
        if (shopkeeper != null) publish(shopkeeper, order, event, Map.of());
    }

    private void toShopkeeper(ShopOrder order, Event event, Map<String, String> details, long afterSaleId) {
        Long shopkeeper = shopkeeperOf(order);
        if (shopkeeper == null) return;
        notifications.publish(new OrderNotice(shopkeeper, order.id(), order.orderNo(), event,
                withAfterSale(details, afterSaleId), dedupeKey(order, event) + ":" + afterSaleId));
    }

    /** 售后的通知点开要落到那张售后单：带上它的 id。 */
    private static Map<String, String> withAfterSale(Map<String, String> details, long afterSaleId) {
        Map<String, String> merged = new LinkedHashMap<>(details);
        merged.put("afterSaleId", String.valueOf(afterSaleId));
        return merged;
    }

    /** 店铺查不到只会是数据被删了：没有收件人就不发，订单本身照常。 */
    private Long shopkeeperOf(ShopOrder order) {
        List<Merchant> shop = merchants.findAllByIds(List.of(order.merchantId()));
        return shop.isEmpty() ? null : shop.getFirst().ownerUserId();
    }

    private void publish(long recipientId, ShopOrder order, Event event, Map<String, String> details) {
        notifications.publish(new OrderNotice(recipientId, order.id(), order.orderNo(), event, details,
                dedupeKey(order, event)));
    }

    /** 每件事在一张单上只发生一次（付款未入账除外，见 {@link #paymentUnapplied}）。 */
    private static String dedupeKey(ShopOrder order, Event event) {
        return "order:" + order.id() + ":" + event.name();
    }
}
