package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.service.RequestRateLimiter;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final CookieCsrfFilter cookieCsrfFilter;
    private final RuntimeSettingsProvider runtimeSettings;

    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            CookieCsrfFilter cookieCsrfFilter
    ) {
        this(jwtAuthenticationFilter, cookieCsrfFilter, RuntimeSettingsProvider.DEFAULTS);
    }

    @Autowired
    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            CookieCsrfFilter cookieCsrfFilter,
            ObjectProvider<RuntimeSettingsProvider> runtimeSettingsProvider
    ) {
        this(
                jwtAuthenticationFilter,
                cookieCsrfFilter,
                runtimeSettingsProvider == null
                        ? RuntimeSettingsProvider.DEFAULTS
                        : runtimeSettingsProvider.getIfAvailable(() -> RuntimeSettingsProvider.DEFAULTS)
        );
    }

    SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            CookieCsrfFilter cookieCsrfFilter,
            RuntimeSettingsProvider runtimeSettings
    ) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.cookieCsrfFilter = cookieCsrfFilter;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
    }

    /**
     * 后台角色层级，统一作用于 URL 规则与方法级授权。
     *
     * <p>管理员继承审核员及普通用户权限；商户角色仅继承普通用户权限，店铺操作仍须核验所有权。</p>
     */
    @Bean
    public RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.fromHierarchy(
                "ROLE_ADMIN > ROLE_EDITOR\n"
                        + "ROLE_EDITOR > ROLE_USER\n"
                        + "ROLE_MERCHANT > ROLE_USER"
        );
    }

    @Bean
    public SecurityFilterChain filterChain(
            HttpSecurity http,
            ObjectProvider<RequestRateLimiter> rateLimiters
    ) throws Exception {
        RequestRateLimiter rateLimiter = rateLimiters == null ? null : rateLimiters.getIfAvailable();
        http
                .cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(new ApiAuthenticationEntryPoint())
                        .accessDeniedHandler(new ApiAccessDeniedHandler()))
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/error").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/openapi.json").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/oauth/token", "/api/oauth/revoke").permitAll()
                        .requestMatchers(WebSessionOnlyPaths.ANT_PATTERNS)
                                .access((identity, context) -> new AuthorizationDecision(
                                        identity.get().getPrincipal() instanceof AuthenticatedAccount
                                                && context.getRequest().getAttribute(JwtAuthenticationFilter.NATIVE_CLIENT_ATTRIBUTE) == null))
                        .requestMatchers("/api/v1/me/**", "/api/v1/checkouts").authenticated();
                    BusinessApiAccess.configure(auth);
                    auth.anyRequest().denyAll();
                })
                .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin()))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(cookieCsrfFilter, JwtAuthenticationFilter.class)
                .addFilterAfter(new OpenApiRateLimitFilter(rateLimiter), JwtAuthenticationFilter.class)
                .addFilterAfter(new MaintenanceModeFilter(runtimeSettings), OpenApiRateLimitFilter.class)
                .addFilterAfter(new GuestBrowseAccessFilter(runtimeSettings), MaintenanceModeFilter.class)
                .addFilterAfter(new FeatureModuleAccessFilter(runtimeSettings), GuestBrowseAccessFilter.class);

        return http.build();
    }
}
