package com.eypasoft.euframe.user.developer.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * OAuth 2.0 回调地址白名单领域规则（遵循 RFC 6749 §3.1.2 与 RFC 8252 原生应用规范）。
 *
 * <ul>
 *   <li>严禁包含 URI fragment（{@code #}），阻断隐式流令牌泄露与参数截断攻击；</li>
 *   <li>Web 地址必须使用 {@code https}，仅本地回环（{@code localhost} / {@code 127.0.0.1} / {@code [::1]}）允许 {@code http}；</li>
 *   <li>原生客户端允许使用自定义私有 Scheme（如 {@code myapp://oauth/callback}），严禁可执行或内联危险协议。</li>
 * </ul>
 */
public final class RedirectUriPolicy {

    public static final int MAX_REDIRECT_URIS = 10;
    public static final int MAX_URI_LENGTH = 512;

    private static final Pattern SCHEME_PATTERN = Pattern.compile("^[a-z][a-z0-9+.-]{1,31}$");
    private static final Set<String> FORBIDDEN_SCHEMES = Set.of(
            "javascript", "data", "file", "vbscript", "blob", "about", "mailto", "tel", "ws", "wss", "ftp", "jar", "view-source"
    );

    private RedirectUriPolicy() { }

    public static List<String> validateList(List<String> rawUris) {
        if (rawUris == null || rawUris.isEmpty()) {
            throw new BusinessException(400, "developer.redirect_uri_required", "请至少登记一个回调地址");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String candidate : rawUris) {
            if (candidate == null || candidate.isBlank()) continue;
            normalized.add(validateSingle(candidate));
            if (normalized.size() > MAX_REDIRECT_URIS) {
                throw new BusinessException(400, "developer.redirect_uri_limit",
                        "单个应用最多登记 " + MAX_REDIRECT_URIS + " 个回调地址");
            }
        }
        if (normalized.isEmpty()) {
            throw new BusinessException(400, "developer.redirect_uri_required", "请至少登记一个有效的回调地址");
        }
        return new ArrayList<>(normalized);
    }

    public static String validateSingle(String rawUri) {
        if (rawUri == null) {
            throw invalidUri("回调地址不能为空");
        }
        String trimmed = rawUri.strip();
        if (trimmed.isEmpty() || trimmed.length() > MAX_URI_LENGTH) {
            throw invalidUri("回调地址为空或超过 512 字符限制");
        }
        if (trimmed.indexOf('#') >= 0) {
            throw invalidUri("OAuth 回调地址不得包含 # 片段");
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException malformed) {
            throw invalidUri("回调地址不是合法的绝对 URI");
        }
        if (!uri.isAbsolute() || uri.getScheme() == null) {
            throw invalidUri("回调地址必须包含协议头");
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!SCHEME_PATTERN.matcher(scheme).matches() || FORBIDDEN_SCHEMES.contains(scheme)) {
            throw invalidUri("不支持该回调地址协议头");
        }
        if (uri.getRawUserInfo() != null) {
            throw invalidUri("回调地址不得包含用户信息段");
        }
        if ("https".equals(scheme)) {
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                throw invalidUri("HTTPS 回调地址必须包含合法主机名");
            }
            return trimmed;
        }
        if ("http".equals(scheme)) {
            String host = uri.getHost();
            if (host == null || !isLoopbackHost(host.toLowerCase(Locale.ROOT))) {
                throw invalidUri("HTTP 回调地址仅允许 localhost 或本地回环地址，生产环境请使用 HTTPS");
            }
            return trimmed;
        }
        if (uri.isOpaque() || (uri.getHost() == null && (uri.getPath() == null || uri.getPath().isBlank()))) {
            throw invalidUri("自定义协议回调地址必须包含明确的主机段或路径段");
        }
        return trimmed;
    }

    private static boolean isLoopbackHost(String host) {
        return "localhost".equals(host) || "127.0.0.1".equals(host) || "[::1]".equals(host) || "::1".equals(host);
    }

    private static BusinessException invalidUri(String message) {
        return new BusinessException(400, "developer.invalid_redirect_uri", message);
    }
}
