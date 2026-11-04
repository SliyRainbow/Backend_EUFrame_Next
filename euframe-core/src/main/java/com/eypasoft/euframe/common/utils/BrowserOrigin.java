package com.eypasoft.euframe.common.utils;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;

/**
 * 浏览器眼里一个地址的来源（{@code scheme://host[:port]}），给内容安全策略的来源列表用。
 *
 * <p>只认 https；http 只认本机回环地址（开发机上的 MinIO 之类）。带用户信息、无法解析的地址不算；路径、查询串、
 * 片段一律去掉，默认端口不写。结果只由主机名字符、冒号、斜杠和方括号组成，写进响应头混不进别的指令。</p>
 */
public final class BrowserOrigin {

    private BrowserOrigin() {
    }

    /** 绝对地址的来源；站内路径、非 https（回环地址除外）、无法解析的地址为空。 */
    public static Optional<String> of(String url) {
        if (url == null || url.isBlank()) return Optional.empty();
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (URISyntaxException invalid) {
            return Optional.empty();
        }
        String host = uri.getHost();
        if (uri.getScheme() == null || host == null || host.isBlank() || uri.getRawUserInfo() != null) {
            return Optional.empty();
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        host = host.toLowerCase(Locale.ROOT);
        boolean secure = "https".equals(scheme);
        if (!secure && !("http".equals(scheme) && loopback(host))) return Optional.empty();
        int port = uri.getPort();
        boolean defaultPort = port == -1 || port == (secure ? 443 : 80);
        return Optional.of(scheme + "://" + host + (defaultPort ? "" : ":" + port));
    }

    private static boolean loopback(String host) {
        return "localhost".equals(host) || "127.0.0.1".equals(host) || "[::1]".equals(host);
    }
}
