package com.eypasoft.euframe.common.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 只在请求确实来自受信反向代理时解析转发头，防止客户端伪造 X-Forwarded-For 绕过限流。
 */
@Component
public class ClientIpResolver {

    private final Set<String> trustedProxies;

    public ClientIpResolver(
            @Value("${app.security.trusted-proxies:127.0.0.1,::1}") String trustedProxies
    ) {
        this.trustedProxies = Arrays.stream(trustedProxies.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .map(ClientIpResolver::normalize)
                .collect(Collectors.toUnmodifiableSet());
    }

    public String resolve(HttpServletRequest request) {
        String remoteAddress = normalize(request.getRemoteAddr());
        if (!trustedProxies.contains(remoteAddress)) return remoteAddress;

        String forwarded = firstForwardedAddress(request.getHeader("X-Forwarded-For"));
        if (forwarded != null) return forwarded;

        String realIp = validAddress(request.getHeader("X-Real-IP"));
        return realIp != null ? realIp : remoteAddress;
    }

    private static String firstForwardedAddress(String value) {
        if (value == null || value.isBlank()) return null;
        int comma = value.indexOf(',');
        return validAddress(comma >= 0 ? value.substring(0, comma) : value);
    }

    private static String validAddress(String value) {
        if (value == null) return null;
        String candidate = normalize(value);
        if (candidate.isEmpty() || candidate.length() > 45 || !candidate.matches("[0-9A-Fa-f:.]+")) return null;
        try {
            return InetAddress.getByName(candidate).getHostAddress();
        } catch (UnknownHostException exception) {
            return null;
        }
    }

    private static String normalize(String value) {
        if (value == null) return "";
        String normalized = value.trim();
        if (normalized.startsWith("[") && normalized.endsWith("]")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        int zone = normalized.indexOf('%');
        return zone >= 0 ? normalized.substring(0, zone) : normalized;
    }
}
