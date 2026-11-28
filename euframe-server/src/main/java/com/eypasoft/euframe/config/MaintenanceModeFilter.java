package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.ApiErrorResponses;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.net.URI;

/**
 * 全站维护模式门禁过滤器。
 *
 * <p>维护模式关闭时直接放行；开启后仅允许健康检查、公开系统设置、站点品牌图标、支付渠道回调、
 * 管理员登录/刷新/登出以及具备 {@code ROLE_ADMIN} 权限的请求通过，其余流量统一返回 503 与业务码
 * {@link ApiBusinessCode#MAINTENANCE_MODE}。</p>
 */
public class MaintenanceModeFilter extends RuntimePolicyFilter {

    private static final String DEFAULT_MAINTENANCE_MESSAGE = "系统正在维护升级，请稍后再试";

    private final RuntimeSettingsProvider runtimeSettings;

    public MaintenanceModeFilter(RuntimeSettingsProvider runtimeSettings) {
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
    }

    @Override
    protected boolean allowRequest(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response
    ) throws IOException {
        RuntimeSettingsProvider.MaintenanceSettings maintenance =
                RuntimeSettingsProvider.MaintenanceSettings.of(runtimeSettings);
        if (!maintenance.enabled()) {
            return true;
        }

        String method = request.getMethod();
        String path = extractPath(request);
        if (isAlwaysAllowed(method, path)) {
            return true;
        }

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean authenticated = auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken);
        if (authenticated) {
            if (isAdmin(auth) || ("GET".equalsIgnoreCase(method) && "/api/v1/me/profile".equals(path))) {
                return true;
            }
        } else if (canAttemptSessionRefresh(request, path)) {
            return true;
        }

        response.setHeader(HttpHeaders.RETRY_AFTER, "60");
        String message = maintenance.notice().isEmpty() ? DEFAULT_MAINTENANCE_MESSAGE : maintenance.notice();
        ApiErrorResponses.write(request, response, FailureReason.MAINTENANCE_MODE, message);
        return false;
    }

    private boolean isAlwaysAllowed(String method, String path) {
        if ("OPTIONS".equalsIgnoreCase(method)) return true;
        if ("/error".equals(path) || "/actuator/health".equals(path) || path.startsWith("/actuator/health/")) {
            return true;
        }
        if ("/api/commerce/payments/epay/notify".equals(path) || "/api/oauth/revoke".equals(path)
                || "/api/v1/auth/native/sessions/revoke".equals(path)) return true;
        if ("/oauth/qq/callback".equals(path) || "/api/v1/auth/login".equals(path) || "/api/v1/auth/refresh".equals(path)
                || "/api/v1/auth/logout".equals(path)
                || path.startsWith("/api/v1/auth/qq/")) {
            return true;
        }
        if ("GET".equalsIgnoreCase(method)) {
            if (path.startsWith("/api/v1/system/")) return true;
            if (matchesConfiguredAssetPath(path, runtimeSettings.logoUrl())
                    || matchesConfiguredAssetPath(path, runtimeSettings.faviconUrl())) {
                return true;
            }
        }
        return false;
    }

    private static boolean canAttemptSessionRefresh(HttpServletRequest request, String path) {
        if (!"/api/v1/me/profile".equals(path) && !path.startsWith("/api/v1/admin/")) {
            return false;
        }
        return Boolean.TRUE.equals(request.getAttribute(JwtAuthenticationFilter.EXPIRED_TOKEN_ATTRIBUTE))
                || ApiAuthenticationEntryPoint.hasSessionHint(request);
    }

    private static boolean isAdmin(Authentication auth) {
        for (GrantedAuthority authority : auth.getAuthorities()) {
            if ("ROLE_ADMIN".equals(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    static String extractPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        return contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)
                ? uri.substring(contextPath.length())
                : uri;
    }

    static boolean matchesConfiguredAssetPath(String requestPath, String assetUrl) {
        if (assetUrl == null || assetUrl.isBlank()) return false;
        String candidate = assetUrl.strip();
        if (candidate.startsWith("/")) {
            int queryIdx = candidate.indexOf('?');
            String normalized = queryIdx >= 0 ? candidate.substring(0, queryIdx) : candidate;
            return normalized.equals(requestPath);
        }
        try {
            URI parsed = URI.create(candidate);
            return parsed.getPath() != null && parsed.getPath().equals(requestPath);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }
}
