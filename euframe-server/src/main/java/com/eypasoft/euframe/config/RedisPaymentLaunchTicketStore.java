package com.eypasoft.euframe.config;

import com.eypasoft.euframe.commerce.payment.application.PaymentForm;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentLaunchTicketStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Redis-backed single-use {@link PaymentLaunchTicketStore} using atomic {@code GETDEL}.
 */
@Repository
@Primary
public class RedisPaymentLaunchTicketStore implements PaymentLaunchTicketStore {

    private static final Logger log = LoggerFactory.getLogger(RedisPaymentLaunchTicketStore.class);
    private static final String KEY_PREFIX = "commerce:payment:launch:";

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public RedisPaymentLaunchTicketStore(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    @Override
    public void save(String ticket, PaymentForm form, Duration ttl) {
        Objects.requireNonNull(ticket, "ticket");
        Objects.requireNonNull(form, "form");
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("Launch ticket TTL must be positive");
        }
        try {
            String payload = objectMapper.writeValueAsString(form);
            redis.opsForValue().set(KEY_PREFIX + ticket, payload, ttl);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Failed to serialize payment launch form", failure);
        }
    }

    @Override
    public Optional<PaymentForm> consume(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            return Optional.empty();
        }
        String payload = redis.opsForValue().getAndDelete(KEY_PREFIX + ticket);
        if (payload == null || payload.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(payload, PaymentForm.class));
        } catch (JsonProcessingException | IllegalArgumentException invalid) {
            log.warn("payment launch ticket payload rejected reason=invalid_payload");
            return Optional.empty();
        }
    }
}
