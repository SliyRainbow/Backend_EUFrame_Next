package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderLineView;
import com.eypasoft.euframe.commerce.application.port.in.OrderShipmentView;
import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderShipment;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;

import java.util.List;
import java.util.Map;

/**
 * 订单聚合到买家、商户和平台共用查询投影的转换。
 */
public final class OrderViews {

    private OrderViews() {
    }

    /** 时间来自订单事实，查询与支付返回同一份创建时间。店铺查不到（{@code seller} 为 null）时名与头像都留空。 */
    public static OrderView of(ShopOrder order, MerchantSummary seller) {
        return of(order, seller, true);
    }

    /** 带站点积分支付策略的订单视图：当积分支付关闭时 {@code pointsPayable} 返回 false。 */
    public static OrderView of(ShopOrder order, MerchantSummary seller, boolean allowPointsPayment) {
        return of(order, seller, null, null, allowPointsPayment);
    }

    /** 平台后台订单投影：同时附带批量解析好的店铺名片与买家昵称头像。 */
    public static OrderView of(ShopOrder order, MerchantSummary seller, String buyerName, String buyerAvatarUrl) {
        return of(order, seller, buyerName, buyerAvatarUrl, true);
    }

    /** 平台后台订单投影（含站点积分支付策略）：同时附带店铺名片与买家昵称头像。 */
    public static OrderView of(ShopOrder order, MerchantSummary seller, String buyerName, String buyerAvatarUrl,
                               boolean allowPointsPayment) {
        List<OrderLine> lines = order.lines();
        boolean cashPayable = !lines.isEmpty() && lines.stream().allMatch(OrderLine::payableByCash);
        boolean pointsPayable = allowPointsPayment && !lines.isEmpty() && lines.stream().allMatch(OrderLine::payableByPoints);
        return new OrderView(
                order.id(),
                order.orderNo(),
                order.buyerUserId(),
                buyerName,
                buyerAvatarUrl,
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
                lines.stream().map(OrderViews::of).toList(),
                of(order.shipment()),
                cashPayable,
                pointsPayable,
                order.buyerNote());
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
                line.imageUrl(),
                line.unitPriceAmount(),
                line.unitPricePoints(),
                line.quantity(),
                line.lineTotalAmount(),
                line.lineTotalPoints());
    }

    /** 批量加载订单买家的账户名片（展示名与头像），避免逐单查询。 */
    static Map<Long, IdentityAccountView> resolveBuyers(List<ShopOrder> orders, IdentityAccountDirectory accounts) {
        List<Long> buyerIds = orders.stream().map(ShopOrder::buyerUserId).distinct().toList();
        if (buyerIds.isEmpty()) return Map.of();
        return accounts.findByIds(buyerIds);
    }

    static String buyerDisplayName(IdentityAccountView buyer) {
        return buyer != null ? buyer.displayName() : null;
    }

    static String buyerAvatarUrl(IdentityAccountView buyer) {
        return buyer != null && buyer.avatar() != null && !buyer.avatar().isBlank()
                ? buyer.avatar().trim()
                : null;
    }
}
