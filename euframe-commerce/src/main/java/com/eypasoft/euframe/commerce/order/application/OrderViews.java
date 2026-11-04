package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderLineView;
import com.eypasoft.euframe.commerce.application.port.in.OrderShipmentView;
import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderShipment;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;

/**
 * 聚合到只读投影的转换。与 product 子域的 ProductViews 同理：
 * 买家/商户/平台后台都会要同一份订单视图，各写一遍迟早分叉。
 */
public final class OrderViews {

    private OrderViews() {
    }

    /** 时间来自订单事实，查询与支付返回同一份创建时间。店铺查不到（{@code seller} 为 null）时名与头像都留空。 */
    public static OrderView of(ShopOrder order, MerchantSummary seller) {
        return new OrderView(
                order.id(),
                order.orderNo(),
                order.buyerUserId(),
                order.merchantId(),
                seller == null ? null : seller.displayName(),
                seller == null ? null : seller.avatarUrl(),
                order.status(),
                order.paymentMethod(),
                order.totalAmount(),
                order.totalPoints(),
                order.shippingAmount(),
                order.shippingPoints(),
                order.discountAmount(),
                order.paidAt(),
                order.cancelledAt(),
                order.cancelReason(),
                order.createdAt(),
                order.lines().stream().map(OrderViews::of).toList(),
                of(order.shipment()));
    }

    /** 发货信息；只有 V57 之前的旧单没有，返回 null。 */
    public static OrderShipmentView of(OrderShipment shipment) {
        if (shipment == null) return null;
        Consignee consignee = shipment.consignee();
        return new OrderShipmentView(
                consignee.name(),
                consignee.phone(),
                consignee.province(),
                consignee.city(),
                consignee.district(),
                consignee.detail(),
                consignee.postalCode(),
                shipment.carrier(),
                shipment.trackingNo(),
                shipment.shippedAt(),
                shipment.merchantNote(),
                shipment.confirmedAt());
    }

    public static OrderLineView of(OrderLine line) {
        return new OrderLineView(
                line.id(),
                line.productId(),
                line.skuId(),
                line.productTitle(),
                line.skuName(),
                line.unitPriceAmount(),
                line.unitPricePoints(),
                line.quantity(),
                line.lineTotalAmount(),
                line.lineTotalPoints());
    }
}
