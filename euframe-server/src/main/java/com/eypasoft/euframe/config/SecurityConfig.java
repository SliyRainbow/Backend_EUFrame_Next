package com.eypasoft.euframe.config;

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

    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            CookieCsrfFilter cookieCsrfFilter
    ) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.cookieCsrfFilter = cookieCsrfFilter;
    }

    /**
     * 后台角色层级：管理员包含审核员权限，审核员包含普通用户权限。
     *
     * 这样 @PreAuthorize("hasRole('EDITOR')") / requestMatchers().hasRole('EDITOR') 会自动放行
     * ADMIN，避免每个审核接口都重复写 hasAnyRole('ADMIN','EDITOR')。
     *
     * 角色定义（写在 User.role 字段，纯字符串）：
     *   ADMIN       —— 管理员：系统配置、存储、用户高风险操作及全部审核能力
     *   EDITOR      —— 审核员：仪表盘、用户日常管理、内容审核、公告发布
     *   MERCHANT    —— 商户：只继承普通用户权限，不进入管理后台
     *   USER        —— 普通用户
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
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                // 未认证访问受保护 URL：过期令牌 → 401 + 40101（客户端静默刷新），
                // 其余 → 403（与历史默认一致）。见 ExpiredTokenAwareEntryPoint。
                .exceptionHandling(handling -> handling.authenticationEntryPoint(new ExpiredTokenAwareEntryPoint()))
                // 纯 JWT 无状态架构：认证只来自 Bearer/cookie 里的令牌（QQ OAuth state 存 Redis），
                // 显式 STATELESS 防止将来误引入依赖 HttpSession 的组件时静默降级。
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/actuator/**").hasRole("ADMIN")
                        // Springdoc / Swagger 端点放行；生产环境可在 application.yml 关掉 springdoc 自身。
                        .requestMatchers("/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        // ws-ticket 必须已登录（短期票据换取）。
                        // logout 匿名可达（B6）：access 过期时请求没有认证态，撤销会话 family
                        // 依赖刷新 cookie 而非认证——否则过期会话无法真正登出（family 残活 30 天）。
                        .requestMatchers("/api/auth/ws-ticket").authenticated()
                        // refresh 匿名可达：access 过期时请求没有认证态，身份来自刷新 cookie（B6）
                        .requestMatchers("/api/auth/login", "/api/auth/register", "/api/auth/refresh", "/api/auth/logout", "/api/auth/qq/start", "/api/auth/qq/callback", "/api/auth/qq/bind").permitAll()
                        .requestMatchers("/api/search/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/content/articles/*/edit").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/content/authors/me/articles").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/content/creator/**").authenticated()
                        // The catalog root and lookup endpoint expose an owner's private media inventory.
                        .requestMatchers(HttpMethod.GET, "/api/content/media-assets", "/api/content/media-assets/lookup").authenticated()
                        // 上传会话状态/分片列表是所有者私有资源，必须先于公开 GET /api/content/** 匹配。
                        .requestMatchers("/api/content/media-upload-sessions/**").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/content/articles/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/content/feed").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/content/video-episodes/*/danmaku").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/interaction/articles/*/comments").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/interaction/articles/*/status").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/interaction/users/*/comments").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/collections/users/*/articles").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/content/**").permitAll()
                        // 公开站点设置（功能模块开关 / 站点信息 / 公告）：前台游客也需读取
                        .requestMatchers(HttpMethod.GET, "/api/system/**").permitAll()

                        .requestMatchers("/ws/**", "/api/ws/**").permitAll()
                        // 文件上传仅服务于已登录用户的头像/横幅
                        .requestMatchers("/api/file/**").authenticated()

                        // 高敏感管理：仅 ADMIN
                        // - 改用户密码 / 角色 / 资金调整 都属于"能撼动业务核心"的操作
                        .requestMatchers(HttpMethod.POST, "/api/admin/users/*/wallet").hasRole("ADMIN")
                        // - 授予/撤销内容分级通行证与改角色同级敏感（扩大他人可见内容范围）。
                        //   必须排在下方 /api/admin/users/** 的 EDITOR 规则之前——matcher 顺序敏感
                        .requestMatchers(HttpMethod.POST, "/api/admin/users/*/content-access-pass").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/admin/users/*/content-access-pass").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/admin/growth/users/*/adjust").hasRole("ADMIN")
                        // 基础设施凭据只允许超级管理员；站点与运营配置由控制器继续按配置键、字段做细粒度授权。
                        .requestMatchers("/api/admin/system/storage/**").hasRole("ADMIN")
                        .requestMatchers("/api/admin/system/**").hasRole("EDITOR")
                        // 内容审核：EDITOR 即可（管理员自动包含 EDITOR 权限，依赖 RoleHierarchy）
                        .requestMatchers("/api/admin/content/**").hasRole("EDITOR")
                        // 论坛管理（版块/审核/处置）：EDITOR 即可
                        // 版主任免及申请包含授权能力，必须先于论坛的 EDITOR 规则。
                        .requestMatchers("/api/admin/forum/boards/*/moderators",
                                "/api/admin/forum/boards/*/moderators/**",
                                "/api/admin/forum/moderator-applications",
                                "/api/admin/forum/moderator-applications/**").hasRole("ADMIN")
                        .requestMatchers("/api/admin/forum/**").hasRole("EDITOR")
                        // 举报中心（跨域：作品/帖子/回复/评论/用户）：EDITOR 即可
                        .requestMatchers("/api/admin/reports/**").hasRole("EDITOR")
                        .requestMatchers("/api/admin/dashboard/**").hasRole("EDITOR")
                        .requestMatchers("/api/admin/users/**").hasRole("EDITOR")
                        // 其它管理后台路径：ADMIN 起步
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")

                        .requestMatchers("/api/messages/**").authenticated()

                        .requestMatchers(HttpMethod.POST, "/api/content/articles").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/content/articles/*").authenticated()
                        .requestMatchers("/api/interaction/**").authenticated()
                        .requestMatchers("/api/collections/**").authenticated()

                        // 论坛：浏览公开，发帖/回帖/点赞需登录
                        .requestMatchers(HttpMethod.GET, "/api/forum/**").permitAll()
                        .requestMatchers("/api/forum/**").authenticated()

                        // 举报：必须登录才能提交
                        .requestMatchers("/api/moderation/**").authenticated()

                        // User profile reads are public, while self-service and follow writes require login.
                        .requestMatchers("/api/users/me", "/api/users/me/**").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/users/*/follow").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/users/**").permitAll()

                        // Growth levels are public; calendar, stats and sign-in are account-specific.
                        .requestMatchers(HttpMethod.GET, "/api/growth/levels").permitAll()
                        .requestMatchers("/api/growth/signin", "/api/growth/signin/**", "/api/growth/stats").authenticated()

                        // Theme market/detail remain public. Personal themes and mutations require login.
                        .requestMatchers("/api/themes/my").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/themes/**").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/themes/**").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/themes/**").permitAll()

                        // Uploaded avatars/banners are public assets; upload itself is protected above.
                        .requestMatchers(HttpMethod.GET, "/api/uploads/**").permitAll()

                        .requestMatchers(HttpMethod.POST, "/api/content/**").authenticated()
                        .anyRequest().denyAll()
                )
                .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin()))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(cookieCsrfFilter, JwtAuthenticationFilter.class);

        return http.build();
    }
}
