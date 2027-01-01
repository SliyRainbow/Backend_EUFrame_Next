package com.eypasoft.euframe.commerce.payment.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Defensive copying helper for raw gateway notification payloads in payment domain models.
 *
 * <p>Uses {@link Collections#unmodifiableMap} over a {@link LinkedHashMap} rather than
 * {@link Map#copyOf} so gateway callback insertion order and {@code null} values are preserved.</p>
 */
final class NotifyPayloads {

    private NotifyPayloads() {}

    static Map<String, Object> copyOf(Map<String, Object> raw) {
        return raw == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(raw));
    }
}
