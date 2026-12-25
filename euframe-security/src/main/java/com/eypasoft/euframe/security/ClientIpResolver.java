package com.eypasoft.euframe.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 仅在直接上游连接匹配受信反向代理白名单（含 CIDR 网段与 IPv6 回环等价地址）时解析转发头，
 * 并自右向左跳过受信代理取首个非受信客户端地址，杜绝伪造最左端 X-Forwarded-For 或触发同步 DNS 查询。
 */
@Component
public class ClientIpResolver {

    private static final Pattern IPV4_LITERAL = Pattern.compile(
            "^(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(?:\\.(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$");
    private static final Pattern IPV6_CHARS = Pattern.compile("^[0-9A-Fa-f:.]+$");

    private final List<IpAddressMatcher> trustedMatchers;

    public ClientIpResolver(
            @Value("${app.security.trusted-proxies:127.0.0.1,::1}") String trustedProxies
    ) {
        List<IpAddressMatcher> matchers = new ArrayList<>();
        if (trustedProxies != null) {
            for (String token : Arrays.asList(trustedProxies.split(","))) {
                String trimmed = normalize(token);
                if (trimmed.isEmpty()) continue;
                try {
                    matchers.add(new IpAddressMatcher(trimmed));
                } catch (IllegalArgumentException ignored) {
                    // 忽略格式无效的代理配置项，保持其余白名单生效
                }
            }
        }
        this.trustedMatchers = List.copyOf(matchers);
    }

    public String resolve(HttpServletRequest request) {
        String rawRemote = normalize(request.getRemoteAddr());
        String canonicalRemote = validAddress(rawRemote);
        String effectiveRemote = canonicalRemote != null ? canonicalRemote : rawRemote;
        if (!isTrustedProxy(effectiveRemote)) {
            return effectiveRemote;
        }

        String forwarded = rightmostUntrustedForwardedAddress(request.getHeader("X-Forwarded-For"));
        if (forwarded != null) return forwarded;

        String realIp = validAddress(request.getHeader("X-Real-IP"));
        return realIp != null ? realIp : effectiveRemote;
    }

    private boolean isTrustedProxy(String address) {
        if (address == null || address.isEmpty()) return false;
        for (IpAddressMatcher matcher : trustedMatchers) {
            try {
                if (matcher.matches(address)) return true;
            } catch (IllegalArgumentException ignored) {
                // 非法字面量一律按非受信处理
            }
        }
        return false;
    }

    private String rightmostUntrustedForwardedAddress(String header) {
        if (header == null || header.isBlank()) return null;
        String[] parts = header.split(",");
        String fallbackTrusted = null;
        for (int i = parts.length - 1; i >= 0; i--) {
            String parsed = validAddress(parts[i]);
            if (parsed == null) {
                // 链路上出现非 IP 伪造项时立即终止向更左侧回溯
                break;
            }
            if (!isTrustedProxy(parsed)) {
                return parsed;
            }
            if (fallbackTrusted == null) {
                fallbackTrusted = parsed;
            }
        }
        return fallbackTrusted;
    }

    static String validAddress(String value) {
        if (value == null) return null;
        String candidate = normalize(value);
        if (candidate.isEmpty() || candidate.length() > 45) return null;
        boolean ipv4 = IPV4_LITERAL.matcher(candidate).matches();
        boolean ipv6 = !ipv4 && candidate.indexOf(':') >= 0 && IPV6_CHARS.matcher(candidate).matches();
        if (!ipv4 && !ipv6) return null;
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
