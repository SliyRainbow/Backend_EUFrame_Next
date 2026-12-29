package com.eypasoft.euframe.commerce.payment.domain;

/**
 * Status lifecycle of a combined cash {@link PaymentGroup}.
 */
public enum PaymentGroupStatus {
    /** Initiated at gateway; awaiting payment confirmation. */
    CREATED,
    /** Gateway confirmed payment and all grouped orders were atomically settled. */
    PAID,
    /** Invalidated before payment (e.g., a member order was cancelled or paid individually). */
    CANCELLED,
    /** Money arrived at gateway after the group was cancelled or a member order left PENDING_PAYMENT; requires refund. */
    UNAPPLIED
}
