package com.eypasoft.euframe.commerce.payment.domain;

import java.math.BigDecimal;

/**
 * One Mall order's membership and cash share inside a {@link PaymentGroup}.
 */
public record PaymentGroupOrder(long orderId, BigDecimal shareAmount) {

    public PaymentGroupOrder {
        if (orderId <= 0) {
            throw new IllegalArgumentException("orderId must be positive");
        }
        if (shareAmount == null || shareAmount.signum() <= 0) {
            throw new IllegalArgumentException("shareAmount must be positive");
        }
    }
}
