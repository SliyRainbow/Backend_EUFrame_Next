package com.eypasoft.euframe.commerce.payment.application.port.out;

import com.eypasoft.euframe.commerce.payment.application.PaymentForm;

import java.time.Duration;
import java.util.Optional;

/**
 * Expiring, single-use store for mobile browser payment launch tickets.
 *
 * <p>Implementations must ensure {@link #consume(String)} atomically removes the ticket so a launch URL
 * can only be redeemed once within its TTL window.</p>
 */
public interface PaymentLaunchTicketStore {

    void save(String ticket, PaymentForm form, Duration ttl);

    Optional<PaymentForm> consume(String ticket);
}
