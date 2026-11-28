package com.eypasoft.euframe.commerce.payment.application;

import java.net.URI;
import java.util.Map;

/** Signed provider form. Clients submit its fields unchanged using a browser POST navigation. */
public record PaymentForm(String action, String method, Map<String, String> fields) {
    public PaymentForm {
        URI target = URI.create(action);
        if (!"POST".equals(method) || target.getHost() == null || target.getUserInfo() != null
                || target.getQuery() != null || target.getFragment() != null
                || !("https".equalsIgnoreCase(target.getScheme()) || "http".equalsIgnoreCase(target.getScheme())
                    && java.util.Set.of("localhost", "127.0.0.1", "[::1]").contains(target.getHost()))) {
            throw new IllegalArgumentException("Invalid payment form destination");
        }
        fields = Map.copyOf(fields);
    }

    @Override public String toString() { return "PaymentForm[method=POST]"; }
}
