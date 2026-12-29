package com.eypasoft.euframe.commerce.payment.adapter.out;

import com.eypasoft.euframe.commerce.payment.application.PaymentForm;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentLaunchTicketStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory fallback {@link PaymentLaunchTicketStore} with TTL expiration and atomic single-use removal.
 *
 * <p>Used in standalone {@code euframe-commerce} tests or deployments without a Redis store; production
 * composition in {@code euframe-server} registers a primary Redis-backed implementation.</p>
 */
@Component
public class InMemoryPaymentLaunchTicketStore implements PaymentLaunchTicketStore {

    private static final int CLEANUP_THRESHOLD = 1024;

    private final ConcurrentHashMap<String, StoredTicket> entries = new ConcurrentHashMap<>();
    private final Clock clock;

    @Autowired
    public InMemoryPaymentLaunchTicketStore() {
        this(Clock.systemUTC());
    }

    public InMemoryPaymentLaunchTicketStore(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void save(String ticket, PaymentForm form, Duration ttl) {
        Objects.requireNonNull(ticket, "ticket");
        Objects.requireNonNull(form, "form");
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("Launch ticket TTL must be positive");
        }
        Instant now = clock.instant();
        if (entries.size() >= CLEANUP_THRESHOLD) {
            entries.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
        }
        entries.put(ticket, new StoredTicket(form, now.plus(ttl)));
    }

    @Override
    public Optional<PaymentForm> consume(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            return Optional.empty();
        }
        StoredTicket stored = entries.remove(ticket);
        if (stored == null || !stored.expiresAt().isAfter(clock.instant())) {
            return Optional.empty();
        }
        return Optional.of(stored.form());
    }

    private record StoredTicket(PaymentForm form, Instant expiresAt) { }
}
