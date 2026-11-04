package com.eypasoft.euframe.commerce.merchant.domain;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * 一张订单要收的运费：现金部分（元，两位小数）与积分部分。订单只会按其中一种付清——
 * 用现金付就收 amount，用积分付就收 points（见 {@link ShippingPolicy#chargeFor}）。
 */
public record ShippingCharge(BigDecimal amount, long points) {

    /** 不收运费。 */
    public static final ShippingCharge NONE = new ShippingCharge(BigDecimal.ZERO.setScale(2), 0L);

    public ShippingCharge {
        Objects.requireNonNull(amount, "amount");
        if (amount.signum() < 0 || points < 0) throw new IllegalArgumentException("shipping cannot be negative");
    }
}
