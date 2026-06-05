package com.eypasoft.euframe.config;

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
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Autowired
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    /**
     * 角色层级。SUPER_ADMIN 包含 ADMIN，ADMIN 包含 EDITOR，EDITOR 包含 USER。
     *
     * 这样 @PreAuthorize("hasRole('ADMIN')") / requestMatchers().hasRole('ADMIN') 会自动放行
     * SUPER_ADMIN，避免每个 ADMIN 路径都要写 hasAnyRole('ADMIN','SUPER_ADMIN')。
     *
     * 角色定义（写在 User.role 字段，纯字符串）：
     *   SUPER_ADMIN —— 系统级管理（删管理员、改密钥），仅 1-2 人持有
     *   ADMIN       —— 普通管理后台权限：用户管理、内容审核、资金调整
     *   EDITOR      —— 仅内容审核 / 编辑，无用户管理 / 资金调整权
     *   USER        —— 普通用户
     */
    @Bean
    public RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.fromHierarchy(
                "ROLE_SUPER_ADMIN > ROLE_ADMIN\n" +
                "ROLE_ADMIN > ROLE_EDITOR\n" +
                "ROLE_EDITOR > ROLE_USER"
        );
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        // Springdoc / Swagger 端点放行；生产环境可在 application.yml 关掉 springdoc 自身。
                        .requestMatchers("/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        // ws-ticket 必须已登录；先于 /api/auth/** 的 permitAll 匹配
                        .requestMatchers("/api/auth/ws-ticket").authenticated()
                        .requestMatchers("/api/auth/**").permitAll()
                        .requestMatchers("/api/search/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/content/**").permitAll()
                        // 公开站点设置（功能模块开关 / 站点信息 / 公告）：前台游客也需读取
                        .requestMatchers(HttpMethod.GET, "/api/system/**").permitAll()

                        .requestMatchers("/ws/**", "/api/ws/**").permitAll()

                        // 高敏感管理：仅 SUPER_ADMIN
                        // - 改用户密码 / 角色 / 资金调整 都属于"能撼动业务核心"的操作
                        .requestMatchers(HttpMethod.POST, "/api/admin/users/*/wallet").hasRole("SUPER_ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/admin/growth/users/*/adjust").hasRole("SUPER_ADMIN")
                        // 内容审核：EDITOR 即可（管理员自动包含 EDITOR 权限，依赖 RoleHierarchy）
                        .requestMatchers("/api/admin/content/**").hasRole("EDITOR")
                        // 其它管理后台路径：ADMIN 起步
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")

                        .requestMatchers("/api/messages/**").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/content/**").authenticated()
                        .anyRequest().permitAll()
                )
                .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin()))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}