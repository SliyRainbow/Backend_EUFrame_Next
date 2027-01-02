package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 订单的只读投影，供买家、商户后台与平台后台共用。
 *
 * <p>刻意不是聚合本身：状态迁移方法只经应用层，视图不带任何能改订单的入口。</p>
 */
public record OrderView(
        long id,
        String orderNo,
        long buyerUserId,
        /** 买家展示名；买家侧自查时不填（null），平台后台批量解析，账号不存在时为 null。 */
        String buyerName,
        /** 买家头像地址；未设置或买家侧自查时为 null，由展示层回退首字头像。 */
        String buyerAvatarUrl,
        long merchantId,
        /** 店铺展示名；商户查不到时为 null，由展示层兜底（与店面商品视图同一约定）。 */
        String merchantName,
        /** 店铺头像（店铺自己设的，否则店主头像）；都没有时为 null，由展示层画首字头像。 */
        String merchantAvatarUrl,
        OrderStatus status,
        /** 用什么付清的；未付款时为 null。 */
        PaymentMethod paymentMethod,
        /** 应付总额（现金）：商品 − 满减 + 现金运费。 */
        BigDecimal totalAmount,
        /** 应付总额（积分）：商品 + 积分运费。 */
        long totalPoints,
        /** 现金运费（开单时按店铺运费设置算定）；包邮或这张单不收现金时为 0。 */
        BigDecimal shippingAmount,
        /** 积分运费；包邮或这张单不收积分时为 0。 */
        long shippingPoints,
        /** 满减（只减现金）；没有为 0。 */
        BigDecimal discountAmount,
        Instant paidAt,
        Instant cancelledAt,
        String cancelReason,
        Instant createdAt,
        List<OrderLineView> lines,
        /** 发货信息。每张订单开单时都带收货快照；只有收货功能上线（V57）之前的旧单为 null。 */
        OrderShipmentView shipment,
        /** 当前订单是否支持现金（余额或在线）支付。 */
        boolean cashPayable,
        /** 当前订单是否支持积分支付（已结合站点 mall_policy.allowPointsPayment 策略）。 */
        boolean pointsPayable,
        /** 买家在结算时为该商户订单填写的可选备注；未填写时为 null。 */
        String buyerNote
) {
    public OrderView {
        lines = List.copyOf(lines == null ? List.of() : lines);
    }

    public OrderView(
            long id,
            String orderNo,
            long buyerUserId,
            String buyerName,
            String buyerAvatarUrl,
            long merchantId,
            String merchantName,
            String merchantAvatarUrl,
            OrderStatus status,
            PaymentMethod paymentMethod,
            BigDecimal totalAmount,
            long totalPoints,
            BigDecimal shippingAmount,
            long shippingPoints,
            BigDecimal discountAmount,
            Instant paidAt,
            Instant cancelledAt,
            String cancelReason,
            Instant createdAt,
            List<OrderLineView> lines,
            OrderShipmentView shipment
    ) {
        this(
                id, orderNo, buyerUserId, buyerName, buyerAvatarUrl,
                merchantId, merchantName, merchantAvatarUrl,
                status, paymentMethod, totalAmount, totalPoints,
                shippingAmount, shippingPoints, discountAmount,
                paidAt, cancelledAt, cancelReason, createdAt, lines, shipment,
                lines != null && !lines.isEmpty() && lines.stream().allMatch(line -> line.unitPriceAmount() != null),
                lines != null && !lines.isEmpty() && lines.stream().allMatch(line -> line.unitPricePoints() != null),
                null
        );
    }

    public OrderView(
            long id,
            String orderNo,
            long buyerUserId,
            long merchantId,
            String merchantName,
            String merchantAvatarUrl,
            OrderStatus status,
            PaymentMethod paymentMethod,
            BigDecimal totalAmount,
            long totalPoints,
            BigDecimal shippingAmount,
            long shippingPoints,
            BigDecimal discountAmount,
            Instant paidAt,
            Instant cancelledAt,
            String cancelReason,
            Instant createdAt,
            List<OrderLineView> lines,
            OrderShipmentView shipment
    ) {
        this(
                id, orderNo, buyerUserId, null, null,
                merchantId, merchantName, merchantAvatarUrl,
                status, paymentMethod, totalAmount, totalPoints,
                shippingAmount, shippingPoints, discountAmount,
                paidAt, cancelledAt, cancelReason, createdAt, lines, shipment,
                lines != null && !lines.isEmpty() && lines.stream().allMatch(line -> line.unitPriceAmount() != null),
                lines != null && !lines.isEmpty() && lines.stream().allMatch(line -> line.unitPricePoints() != null),
                null
        );
    }
}
