package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.exception.ApiErrorResponses;
import org.springframework.http.HttpStatus;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;

/**
 * 游客浏览策略门禁过滤器。
 *
 * <p>当后台关闭 {@code user_policy.allowGuestBrowse} 时，未登录访客仅可访问认证相关接口、公开站点配置、
 * 服务协议文档及品牌图标；当关闭 {@code community_policy.allowGuestView} 时，未登录访客访问论坛接口将统一由
 * {@link ApiAuthenticationEntryPoint} 返回 401/auth.access_expired 引导登录或令牌静默刷新。</p>
 */
public class GuestBrowseAccessFilter extends RuntimePolicyFilter {

    private final RuntimeSettingsProvider runtimeSettings;
    private final ApiAuthenticationEntryPoint entryPoint = new ApiAuthenticationEntryPoint();

    public GuestBrowseAccessFilter(RuntimeSettingsProvider runtimeSettings) {
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
    }

    @Override
    protected boolean allowRequest(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response
    ) throws IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
            return true;
        }

        String method = request.getMethod();
        if ("OPTIONS".equalsIgnoreCase(method)) {
            return true;
        }

        String path = MaintenanceModeFilter.extractPath(request);
        if (!runtimeSettings.allowGuestBrowse() && !isAllowedWhenGuestBrowseDisabled(method, path)) {
            if (request.getAttribute(CatalogAccessFilter.CLIENT_ATTRIBUTE) != null) {
                ApiErrorResponses.write(request, response, HttpStatus.FORBIDDEN, "站点已关闭游客访问");
                return false;
            }
            entryPoint.commence(request, response, null);
            return false;
        }

        if (!RuntimeSettingsProvider.CommunityPolicy.of(runtimeSettings).allowGuestView()
                && ("/api/v1/forum".equals(path) || path.startsWith("/api/v1/forum/"))) {
            entryPoint.commence(request, response, null);
            return false;
        }

        return true;
    }

    private boolean isAllowedWhenGuestBrowseDisabled(String method, String path) {
        if ("/error".equals(path) || "/actuator/health".equals(path) || path.startsWith("/actuator/health/")) {
            return true;
        }
        if (path.startsWith("/v3/api-docs") || path.startsWith("/swagger-ui")) {
            return true;
        }
        if ("/api/v1/openapi.json".equals(path) || path.startsWith("/api/oauth/")) return true;
        if ("/oauth/qq/callback".equals(path) || path.startsWith("/api/v1/auth/") || "/api/commerce/payments/epay/notify".equals(path)) {
            return true;
        }
        if (path.startsWith("/api/ws/")) {
            return true;
        }
        if ("GET".equalsIgnoreCase(method)) {
            if (path.startsWith("/api/v1/system/") || path.startsWith("/api/v1/content/documents")) {
                return true;
            }
            if (MaintenanceModeFilter.matchesConfiguredAssetPath(path, runtimeSettings.logoUrl())
                    || MaintenanceModeFilter.matchesConfiguredAssetPath(path, runtimeSettings.faviconUrl())) {
                return true;
            }
        }
        return false;
    }
}
