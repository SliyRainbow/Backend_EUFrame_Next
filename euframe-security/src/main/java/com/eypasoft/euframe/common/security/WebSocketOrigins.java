package com.eypasoft.euframe.common.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/** Origin configuration shared by the STOMP handshake and SockJS HTTP transports. */
@Component
public final class WebSocketOrigins {

    private final List<String> origins;

    public WebSocketOrigins(@Value("${app.security.ws-allowed-origins:${app.security.allowed-origins:http://localhost:3000,http://127.0.0.1:3000}}") String configured) {
        origins = Arrays.stream(configured.split(",")).map(String::strip).filter(value -> !value.isEmpty()).toList();
    }

    public String[] handshakePatterns() {
        return origins.toArray(String[]::new);
    }

    /** Cookie-bearing HTTP transports require an explicitly registered browser origin. */
    public boolean permitsTransportPost(String origin) {
        return origin != null && (origin.startsWith("https://") || origin.startsWith("http://"))
                && !origin.contains("*") && origins.contains(origin);
    }
}
