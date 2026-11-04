package com.eypasoft.euframe.commerce.order.domain;

import java.math.BigDecimal;
import java.util.List;

/**
 * 一张单的商品部分（不含运费）：现金与积分小计，以及能用哪种方式付——每行都有现金价才能用现金（余额、在线支付）付，
 * 每行都有积分价才能用积分付。订单总额与结算报价都从这一处算，不各算一遍。
 *
 * @param amount 现金小计；只收积分的行按 0 计
 * @param points 积分小计；只收现金的行按 0 计
 */
public record OrderGoods(BigDecimal amount, long points, boolean cashPayable, boolean pointsPayable) {

    public static OrderGoods of(List<OrderLine> lines) {
        BigDecimal amount = lines.stream().map(OrderLine::lineTotalAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        // 精确加法：溢出就失败，而不是绕回一个很小的总额（行数、数量、单价都有上限，正常走不到）
        long points = lines.stream().mapToLong(OrderLine::lineTotalPoints).reduce(0L, Math::addExact);
        return new OrderGoods(amount, points, lines.stream().allMatch(OrderLine::payableByCash),
                lines.stream().allMatch(OrderLine::payableByPoints));
    }

    /** 应付现金：商品 − 满减 + 现金运费。 */
    public BigDecimal payableAmount(OrderCharges charges) {
        return amount.subtract(charges.discountAmount()).add(charges.shippingAmount());
    }

    /** 应付积分：商品 + 积分运费（满减不减积分）。溢出就失败，不绕回。 */
    public long payablePoints(OrderCharges charges) {
        return Math.addExact(points, charges.shippingPoints());
    }
}
