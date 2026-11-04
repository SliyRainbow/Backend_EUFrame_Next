package com.eypasoft.euframe.commerce.order.domain;

import com.eypasoft.euframe.commerce.merchant.domain.ShippingCharge;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * 一张单在商品之外的加减，开单时算定、之后不变：运费（现金与积分各一份，付哪种收哪种）与满减（只减现金）。
 *
 * <p>应付现金 = 商品现金小计 − 满减 + 现金运费；应付积分 = 商品积分小计 + 积分运费。
 * 能不能这样加减（有现金运费或满减的单每行都得收现金……）由订单聚合对着它的行判断。</p>
 *
 * @param discountAmount 满减（元）；没有为 0
 */
public record OrderCharges(BigDecimal shippingAmount, long shippingPoints, BigDecimal discountAmount) {

    /** 不收运费、不减。 */
    public static final OrderCharges NONE = new OrderCharges(BigDecimal.ZERO, 0L, BigDecimal.ZERO);

    public OrderCharges {
        shippingAmount = cents(shippingAmount, "shippingAmount");
        discountAmount = cents(discountAmount, "discountAmount");
        if (shippingPoints < 0) throw new IllegalArgumentException("shipping points cannot be negative");
    }

    public static OrderCharges of(ShippingCharge shipping, BigDecimal discountAmount) {
        return new OrderCharges(shipping.amount(), shipping.points(), discountAmount);
    }

    private static BigDecimal cents(BigDecimal value, String name) {
        Objects.requireNonNull(value, name);
        if (value.signum() < 0) throw new IllegalArgumentException(name + " cannot be negative");
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }
}
