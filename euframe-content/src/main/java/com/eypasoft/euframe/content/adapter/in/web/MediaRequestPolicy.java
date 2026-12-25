package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.SharedCookieDomain;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.Disposition;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 站内持久媒体地址（{@code /api/v1/media/{id}/content}）与浏览器媒体许可请求来源校验策略。
 *
 * <p>基于浏览器 Fetch Metadata（{@code Sec-Fetch-Site} 与 {@code Sec-Fetch-Dest}）阻断外部站点盗链嵌入、
 * 地址栏裸开及无元数据脚本直连；同时识别已列入站点白名单或后台动态配置的 {@code site_basic.siteUrl} 前端源。</p>
 */
@Component
public class MediaRequestPolicy {

    private static final Set<String> SAME_SITE = Set.of("same-origin", "same-site");
    private static final Set<String> EMBED_DESTINATIONS = Set.of("image", "video", "audio", "track", "empty");

    private final Set<String> siteOrigins;
    private final RuntimeSettingsProvider runtimeSettings;

    public MediaRequestPolicy(List<String> siteOrigins) {
        this(siteOrigins, RuntimeSettingsProvider.DEFAULTS);
    }

    public MediaRequestPolicy(List<String> siteOrigins, RuntimeSettingsProvider runtimeSettings) {
        this.siteOrigins = siteOrigins.stream()
                .map(origin -> origin.trim().toLowerCase(Locale.ROOT))
                .filter(origin -> !origin.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
    }

    @Autowired
    public MediaRequestPolicy(
            @Value("${app.security.allowed-origins:}") List<String> siteOrigins,
            ObjectProvider<RuntimeSettingsProvider> runtimeSettingsProvider
    ) {
        this(
                siteOrigins,
                runtimeSettingsProvider == null
                        ? RuntimeSettingsProvider.DEFAULTS
                        : runtimeSettingsProvider.getIfAvailable(() -> RuntimeSettingsProvider.DEFAULTS)
        );
    }

    public boolean allows(HttpServletRequest request, Disposition disposition) {
        String site = request.getHeader("Sec-Fetch-Site");
        if (site == null) {
            String origin = requestOrigin(request);
            return isAllowedSiteOrigin(origin);
        }
        if (!SAME_SITE.contains(site)) return false;
        String destination = request.getHeader("Sec-Fetch-Dest");
        if (disposition == Disposition.ATTACHMENT) return "document".equals(destination);
        return destination != null && EMBED_DESTINATIONS.contains(destination);
    }

    /** 判断给定 {@code Origin} 是否属于当前环境显式信任或后台动态配置的第一方站点源。 */
    public boolean isAllowedSiteOrigin(String origin) {
        if (origin == null || origin.isBlank() || "null".equalsIgnoreCase(origin.trim())) {
            return false;
        }
        String normalized = origin.trim().toLowerCase(Locale.ROOT);
        if (siteOrigins.contains(normalized)) {
            return true;
        }
        return runtimeSettings.siteOrigin().map(normalized::equals).orElse(false);
    }

    /**
     * 判断请求是否来自当前环境白名单信任但无法与边缘媒体网关共享父域 Cookie 的前端源。
     *
     * <p>例如预览站允许本地前端 {@code http://localhost:3600} 代理联调时，浏览器无法向 {@code file.eqmemory.cn}
     * 发送 {@code .eqmemory.cn} 会话 Cookie，此时由服务端显式签发短效 {@code OPEN} 绑定域网关链接；
     * 生产站未将 {@code localhost} 列入白名单时始终返回 {@code false}。</p>
     */
    public boolean requiresCookielessSiteGrant(HttpServletRequest request, Optional<String> sessionCookieDomain) {
        if (sessionCookieDomain == null || sessionCookieDomain.isEmpty()) return false;
        String origin = requestOrigin(request);
        if (!isAllowedSiteOrigin(origin)) return false;
        Optional<String> originHost = SharedCookieDomain.hostOf(origin);
        if (originHost.isEmpty()) return false;
        String sharedDomain = sessionCookieDomain.get().trim().toLowerCase(Locale.ROOT);
        return SharedCookieDomain.of(originHost.get(), sharedDomain)
                .map(matched -> !matched.equals(sharedDomain))
                .orElse(true);
    }

    private static String requestOrigin(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin != null && !"null".equalsIgnoreCase(origin.trim())) {
            return origin.trim().toLowerCase(Locale.ROOT);
        }
        String referer = request.getHeader("Referer");
        if (referer == null) return null;
        try {
            URI uri = URI.create(referer);
            if (uri.getScheme() == null || uri.getRawAuthority() == null) return null;
            return uri.getScheme().toLowerCase(Locale.ROOT) + "://" + uri.getRawAuthority().toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }
}
