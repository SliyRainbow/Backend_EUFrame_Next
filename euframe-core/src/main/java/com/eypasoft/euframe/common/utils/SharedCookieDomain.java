package com.eypasoft.euframe.common.utils;

import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * 站点能把 cookie 设在哪个上级域上，让站点的另一个主机也收得到：站点 {@code eqmemory.cn} 与它的媒体网关
 * {@code file.eqmemory.cn} 共有 {@code eqmemory.cn}。
 *
 * <p>从右往左逐级比较主机名，至少两级相同才算。不查公共后缀表：两个不同的站挂在同一个公共后缀下
 * （{@code a.com.cn} 与 {@code b.com.cn}）会得到 {@code com.cn}，浏览器拒绝这种 cookie，结果只是 cookie
 * 留在站点自己的主机上，不会放宽给别人。IP 地址与单级主机（{@code localhost}）没有上级域。</p>
 */
public final class SharedCookieDomain {

    private SharedCookieDomain() {
    }

    /** 两个主机共有的上级域；任一方不是可以共享的域名时为空。 */
    public static Optional<String> of(String siteHost, String otherHost) {
        String[] site = labels(siteHost);
        String[] other = labels(otherHost);
        if (site.length < 2 || other.length < 2) return Optional.empty();
        int shared = 0;
        while (shared < site.length && shared < other.length
                && site[site.length - 1 - shared].equals(other[other.length - 1 - shared])) {
            shared++;
        }
        if (shared < 2) return Optional.empty();
        return Optional.of(String.join(".", Arrays.copyOfRange(site, site.length - shared, site.length)));
    }

    /** 绝对 http(s) 地址的主机名（小写）；站内路径、无法解析的地址为空。 */
    public static Optional<String> hostOf(String url) {
        if (url == null) return Optional.empty();
        String trimmed = url.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) return Optional.empty();
        try {
            String host = new URI(trimmed).getHost();
            return host == null || host.isBlank() ? Optional.empty() : Optional.of(host.toLowerCase(Locale.ROOT));
        } catch (Exception invalid) {
            return Optional.empty();
        }
    }

    private static String[] labels(String host) {
        if (host == null) return new String[0];
        String normalized = host.trim().toLowerCase(Locale.ROOT);
        if (normalized.endsWith(".")) normalized = normalized.substring(0, normalized.length() - 1);
        // IPv6 字面量、IPv4 地址都不是域名
        if (normalized.isEmpty() || normalized.contains(":") || normalized.startsWith("[")
                || normalized.matches("[0-9.]+")) {
            return new String[0];
        }
        String[] labels = normalized.split("\\.");
        for (String label : labels) {
            if (label.isEmpty()) return new String[0];
        }
        return labels;
    }
}
