package com.eypasoft.euframe.common.model;

import java.math.BigDecimal;

/** Amount limits shared by wallet top-ups and their configurable shortcuts. */
public final class WalletRechargeAmount {

    public static final BigDecimal MAXIMUM = new BigDecimal("50000.00");

    private WalletRechargeAmount() { }

    public static boolean isPositiveCentAmount(BigDecimal amount) {
        return amount != null && amount.signum() > 0 && amount.stripTrailingZeros().scale() <= 2;
    }
}
