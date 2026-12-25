package com.eypasoft.euframe.security;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Origin configuration shared by the STOMP handshake and SockJS HTTP transports. */
@Component
public final class WebSocketOrigins {

    private final List<String> origins;
    private final RuntimeSettingsProvider runtimeSettings;

    public WebSocketOrigins(String configured) {
        this(configured, RuntimeSettingsProvider.DEFAULTS);
    }

    public WebSocketOrigins(String configured, RuntimeSettingsProvider runtimeSettings) {
        this.origins = Arrays.stream(configured.split(",")).map(String::strip).filter(value -> !value.isEmpty()).toList();
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
    }

    @Autowired
    public WebSocketOrigins(
            @Value("${app.security.ws-allowed-origins:${app.security.allowed-origins:http://localhost:3000,http://127.0.0.1:3000}}") String configured,
            ObjectProvider<RuntimeSettingsProvider> runtimeSettingsProvider
    ) {
        this(
                configured,
                runtimeSettingsProvider == null
                        ? RuntimeSettingsProvider.DEFAULTS
                        : runtimeSettingsProvider.getIfAvailable(() -> RuntimeSettingsProvider.DEFAULTS)
        );
    }

    public String[] handshakePatterns() {
        Set<String> all = new LinkedHashSet<>(origins);
        try {
            runtimeSettings.siteOrigin().ifPresent(all::add);
        } catch (RuntimeException ignored) {
            // Fall back to configured origins if runtime settings storage is not ready yet.
        }
        return new ArrayList<>(all).toArray(String[]::new);
    }

    /** Cookie-bearing HTTP transports require an explicitly registered browser origin. */
    public boolean permitsTransportPost(String origin) {
        if (origin == null || !(origin.startsWith("https://") || origin.startsWith("http://")) || origin.contains("*")) {
            return false;
        }
        if (origins.contains(origin)) {
            return true;
        }
        String normalized = origin.strip().toLowerCase(Locale.ROOT);
        return runtimeSettings.siteOrigin().map(normalized::equals).orElse(false);
    }
}
