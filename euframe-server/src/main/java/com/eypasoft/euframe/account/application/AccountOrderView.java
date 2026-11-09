package com.eypasoft.euframe.account.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import java.math.BigDecimal;
import java.time.Instant;

/** A buyer order has one business source and a stable identity within the unified list. */
public record AccountOrderView(String id, Kind kind, OrderView order, PassOrder pass) {
    public enum Kind { SHOP, CONTENT_PASS }

    public record PassOrder(long id, String purchaseNo, String name, Integer durationDays, String paymentMethod,
                            Long paidPoints, BigDecimal paidAmount, Instant expiresAt, boolean expiryKnown, Instant createdAt) { }
}
