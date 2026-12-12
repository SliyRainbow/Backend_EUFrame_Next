package com.eypasoft.euframe.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.util.Arrays;
import java.util.List;

/**
 * 双轨 CORS 安全策略。
 *
 * <ul>
 *   <li><strong>第一方官方域名轨道：</strong>白名单具体 Origin 匹配并允许 {@code Allow-Credentials: true}，支撑浏览器 {@code HttpOnly Cookie} 会话；</li>
 *   <li><strong>第三方开放 API 轨道：</strong>面向外部自定义前端网页开放无凭据跨域（{@code Access-Control-Allow-Origin: *} 且 {@code Allow-Credentials: false}），
 *       仅覆盖 OAuth 2.0 令牌端点与非管理后台、非账号主权的开放 {@code /api/v1/**} 路径，浏览器物理上不会自动附带官网 Cookie。</li>
 * </ul>
 */
@Configuration
public class CorsConfig {

    private static final List<String> ALLOWED_METHODS = List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    private static final List<String> EXPOSED_HEADERS = List.of(
            "X-Request-ID",
            "Content-Disposition",
            "Authorization",
            "Retry-After"
    );

    @Value("${app.security.allowed-origins:http://localhost:3000,http://127.0.0.1:3000}")
    private String allowedOriginsRaw;

    @Bean
    public CorsFilter corsFilter() {
        List<String> officialOrigins = Arrays.stream(allowedOriginsRaw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();

        CorsConfiguration firstPartyConfig = new CorsConfiguration();
        firstPartyConfig.setAllowedOrigins(officialOrigins);
        firstPartyConfig.addAllowedHeader("*");
        firstPartyConfig.setAllowedMethods(ALLOWED_METHODS);
        firstPartyConfig.setAllowCredentials(true);
        firstPartyConfig.setExposedHeaders(EXPOSED_HEADERS);

        CorsConfiguration openApiConfig = new CorsConfiguration();
        openApiConfig.addAllowedOrigin("*");
        openApiConfig.addAllowedHeader("*");
        openApiConfig.setAllowedMethods(ALLOWED_METHODS);
        openApiConfig.setAllowCredentials(false);
        openApiConfig.setExposedHeaders(EXPOSED_HEADERS);

        CorsConfigurationSource source = request -> {
            String origin = request.getHeader("Origin");
            if (origin == null || officialOrigins.contains(origin)) {
                return firstPartyConfig;
            }
            String path = MaintenanceModeFilter.extractPath(request);
            return isExternalOpenApiPath(path) ? openApiConfig : firstPartyConfig;
        };
        return new CorsFilter(source);
    }

    static boolean isExternalOpenApiPath(String path) {
        if (path == null) return false;
        if ("/api/oauth/token".equals(path) || "/api/oauth/revoke".equals(path) || "/api/v1/openapi.json".equals(path)) {
            return true;
        }
        if (!path.startsWith("/api/v1/")) return false;
        if (path.startsWith("/api/v1/admin/")) return false;
        if (WebSessionOnlyPaths.matches(path)) return false;
        return !WebSessionOnlyPaths.isBrowserCookieAuthOnly(path);
    }
}
