package com.eypasoft.euframe.common.utils;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;

/**
 * Normalizes avatar URLs without broadening the application's external HTTP policy.
 */
public final class AvatarUrlNormalizer {
    private static final Set<String> TRUSTED_LEGACY_TENCENT_HOSTS = Set.of(
            "thirdqq.qlogo.cn",
            "q.qlogo.cn",
            "q1.qlogo.cn",
            "q2.qlogo.cn",
            "q3.qlogo.cn",
            "q4.qlogo.cn",
            "qzapp.qlogo.cn"
    );

    private AvatarUrlNormalizer() {
    }

    /** Normalize a value before persistence; invalid or untrusted external HTTP values are rejected. */
    public static String normalizeForWrite(String raw) {
        String normalized = normalize(raw);
        if (normalized == null) {
            throw new BusinessException("头像 URL 不安全或格式不正确");
        }
        return normalized;
    }

    /** Normalize legacy stored data for an API response; unsafe values become an empty fallback. */
    public static String normalizeForResponse(String raw) {
        String normalized = normalize(raw);
        return normalized == null ? "" : normalized;
    }

    private static String normalize(String raw) {
        if (raw == null) return "";
        String value = raw.trim();
        if (value.isEmpty()) return "";

        if (isRelative(value)) return value;

        try {
            boolean protocolRelative = value.startsWith("//");
            URI uri = new URI(protocolRelative ? "https:" + value : value);
            if (protocolRelative) {
                if (uri.getHost() == null || uri.getRawUserInfo() != null
                        || !TRUSTED_LEGACY_TENCENT_HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT))) {
                    return null;
                }
                return uri.toASCIIString();
            }
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null || uri.getRawUserInfo() != null) return null;

            if ("https".equalsIgnoreCase(scheme)) return value;
            if (!"http".equalsIgnoreCase(scheme)) return null;

            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if (!TRUSTED_LEGACY_TENCENT_HOSTS.contains(host)) return null;

            return new URI(
                    "https",
                    null,
                    uri.getHost(),
                    uri.getPort(),
                    uri.getRawPath(),
                    uri.getRawQuery(),
                    uri.getRawFragment()
            ).toASCIIString();
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static boolean isRelative(String value) {
        if (!value.startsWith("/") || value.startsWith("//") || value.contains("\\") || value.contains("..")) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch <= 0x20 || ch == 0x7F || ch == '"' || ch == '\'' || ch == '<' || ch == '>' || ch == '(' || ch == ')') {
                return false;
            }
        }
        return true;
    }
}
