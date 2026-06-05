package com.eypasoft.euframe.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.util.Arrays;
import java.util.List;

/**
 * CORS 配置。
 *
 * 安全要点：
 * - 启用 cookie 鉴权后，origin 必须是**白名单具体值**（不能是 "*"）。
 *   浏览器规范：Access-Control-Allow-Origin: * 与 Allow-Credentials: true 同时存在 → 浏览器拒绝。
 * - 白名单从 application.yml 的 app.security.allowed-origins 读取，支持 dev / prod 不同配置。
 */
@Configuration
public class CorsConfig {

    @Value("${app.security.allowed-origins:http://localhost:3000,http://127.0.0.1:3000}")
    private String allowedOriginsRaw;

    @Bean
    public CorsFilter corsFilter() {
        CorsConfiguration config = new CorsConfiguration();

        List<String> origins = Arrays.stream(allowedOriginsRaw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        config.setAllowedOrigins(origins);

        config.addAllowedHeader("*");
        // 明确列举允许的 HTTP 方法。
        // 之前用 "*" 等同于"任何方法都放行"，包括 TRACE 等存在 XST 风险的方法；
        // 我们的接口只用得到这几个动词，列举出来既精准又便于安全审计。
        config.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        // 浏览器在 cookie 鉴权场景下要求 Allow-Credentials=true 与 Allow-Origin 是具体值匹配
        config.setAllowCredentials(true);

        config.setExposedHeaders(Arrays.asList(
                "X-Perf-SQL",
                "X-Perf-Time",
                "X-Perf-Mem",
                "Authorization"
        ));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return new CorsFilter(source);
    }
}
