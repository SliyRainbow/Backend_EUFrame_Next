package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.user.api.ApplicationTokenAccess;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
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
                "ROLE_ADMIN > ROLE_EDITOR\n" +
                "ROLE_EDITOR > ROLE_USER\n" +
                "ROLE_MERCHANT > ROLE_USER"
        );
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, ApplicationTokenAccess applications) throws Exception {
        http
                .cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                // 没登录 → 401（过期令牌是 auth.access_expired，客户端静默刷新）；登录了但没权限 → 403。
                // 两种均写 RFC 9457 问题详情。见 ApiAuthenticationEntryPoint / ApiAccessDeniedHandler。
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(new ApiAuthenticationEntryPoint())
                        .accessDeniedHandler(new ApiAccessDeniedHandler()))
                // 不使用 Servlet HttpSession。JWT 仍需校验数据库登录会话和账号版本，
                // STATELESS 不表示整个认证系统没有服务端状态。
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/error").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/openapi.json").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/oauth/token", "/api/oauth/revoke", "/api/v1/auth/native/sessions",
                                "/api/v1/auth/native/sessions/refresh", "/api/v1/auth/native/sessions/revoke").permitAll()
                        .requestMatchers("/api/v1/me/applications", "/api/v1/me/applications/**")
                                .access((identity, context) -> new AuthorizationDecision(identity.get().getPrincipal() instanceof AuthenticatedAccount
                                        && context.getRequest().getAttribute(JwtAuthenticationFilter.NATIVE_CLIENT_ATTRIBUTE) == null))
                        .requestMatchers("/api/v1/me/**", "/api/v1/checkouts").authenticated()
                        .requestMatchers(CatalogAccessFilter::isResource).access((identity, context) -> new AuthorizationDecision(
                                context.getRequest().getAttribute(CatalogAccessFilter.CLIENT_ATTRIBUTE) != null
                                || identity.get().getPrincipal() instanceof AuthenticatedAccount));
                    BusinessApiAccess.configure(auth);
                    auth.anyRequest().denyAll();
                })
                .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin()))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(cookieCsrfFilter, JwtAuthenticationFilter.class)
                .addFilterBefore(new CatalogAccessFilter(applications), CookieCsrfFilter.class)
                .addFilterAfter(new MaintenanceModeFilter(runtimeSettings), JwtAuthenticationFilter.class)
                .addFilterAfter(new GuestBrowseAccessFilter(runtimeSettings), MaintenanceModeFilter.class)
                .addFilterAfter(new FeatureModuleAccessFilter(runtimeSettings), GuestBrowseAccessFilter.class);

        return http.build();
    }
}
