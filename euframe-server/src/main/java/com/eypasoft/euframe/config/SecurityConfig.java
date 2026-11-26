package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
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
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                // 没登录 → 401（过期令牌是 40101，客户端静默刷新）；登录了但没权限 → 403。
                // 两种都写标准 Result 信封。见 ApiAuthenticationEntryPoint / ApiAccessDeniedHandler。
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(new ApiAuthenticationEntryPoint())
                        .accessDeniedHandler(new ApiAccessDeniedHandler()))
                // 不使用 Servlet HttpSession。JWT 仍需校验数据库登录会话和账号版本，
                // STATELESS 不表示整个认证系统没有服务端状态。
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
                        // logout 匿名可达：access 过期时请求没有认证态，撤销会话 family
                        // 依赖刷新 cookie 而非认证——否则过期会话无法真正登出（family 残活 30 天）。
                        .requestMatchers("/api/auth/ws-ticket").authenticated()
                        // refresh 匿名可达：access 过期时请求没有认证态，身份来自刷新 cookie
                        .requestMatchers("/api/auth/login", "/api/auth/register", "/api/auth/refresh", "/api/auth/logout",
                                "/api/auth/qq/start", "/api/auth/qq/callback", "/api/auth/qq/bind", "/api/auth/qq/complete").permitAll()
                        // 注册前的邮箱验证码与找回密码：都是还没登录的人用，靠验证码与限流把关
                        .requestMatchers(HttpMethod.POST, "/api/auth/register/email-code", "/api/auth/password-reset",
                                "/api/auth/password-reset/email-code").permitAll()
                        .requestMatchers("/api/search/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/content/articles/*/edit").authenticated()
                        // 小说章节：读一章公开（走下方的 GET /api/content/articles/**），作者编辑时按章加载正文要登录
                        .requestMatchers(HttpMethod.GET, "/api/content/articles/*/chapters/*/edit").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/content/authors/me/articles").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/content/creator/**").authenticated()
                        // The catalog root and lookup endpoint expose an owner's private media inventory.
                        .requestMatchers(HttpMethod.GET, "/api/content/media-assets", "/api/content/media-assets/lookup").authenticated()
                        .requestMatchers(HttpMethod.PATCH, "/api/content/media-assets/*").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/content/media-assets/*").authenticated()
                        // 上传会话状态/分片列表是所有者私有资源，必须先于公开 GET /api/content/** 匹配。
                        .requestMatchers("/api/content/media-upload-sessions/**").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/content/articles/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/content/feed").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/content/video-episodes/*/danmaku").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/interaction/articles/*/comments").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/interaction/articles/*/comments/*/replies").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/interaction/articles/*/comments/*/thread").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/interaction/articles/*/status").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/interaction/users/*/comments").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/collections/users/*/articles").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/content/**").permitAll()
                        // 关注动态与推荐关注都按查看者的关注关系计算，游客没有可看的东西。
                        .requestMatchers(HttpMethod.GET, "/api/feed/following", "/api/feed/following/**").authenticated()
                        // 首页「推荐」游客也能看（热度排序），详情页「相关推荐」与查看者无关、游客也能看；
                        // 只放行这两路 GET，隐私开关、不感兴趣、兴趣、画像等子路径都要登录。
                        .requestMatchers(HttpMethod.GET, "/api/recommendations", "/api/recommendations/related/*").permitAll()
                        .requestMatchers("/api/recommendations/**").authenticated()
                        // 浏览历史只有「我的」：上报、翻看、删除都要登录。
                        .requestMatchers("/api/view-history", "/api/view-history/**").authenticated()
                        // 公开站点设置（功能模块开关 / 站点信息 / 公告）：前台游客也需读取
                        .requestMatchers(HttpMethod.GET, "/api/system/**").permitAll()

                        .requestMatchers("/ws/**", "/api/ws/**").permitAll()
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
                        // 评论管理：用户发的内容，EDITOR 即可
                        .requestMatchers("/api/admin/comments", "/api/admin/comments/**").hasRole("EDITOR")
                        // 推荐效果与兴趣引导选项同属内容运营：EDITOR 即可（控制器同为 EDITOR）
                        .requestMatchers("/api/admin/recommendation/**").hasRole("EDITOR")
                        // 商品评价是买家发的内容，屏蔽与评论管理同级：EDITOR 即可；必须先于下方商城的 ADMIN 规则
                        .requestMatchers("/api/admin/commerce/evaluations", "/api/admin/commerce/evaluations/**").hasRole("EDITOR")
                        // 入驻审核会开出商户、赋予经营能力，属授权类操作，限 ADMIN。
                        // 必须排在下方 /api/admin/** 之前——matcher 顺序敏感。
                        .requestMatchers("/api/admin/commerce/**").hasRole("ADMIN")
                        .requestMatchers("/api/admin/dashboard/**").hasRole("EDITOR")
                        .requestMatchers("/api/admin/users/**").hasRole("EDITOR")
                        // 其它管理后台路径：ADMIN 起步
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")

                        .requestMatchers("/api/messages/**").authenticated()

                        // 店面对游客开放：逛商城不该先要求登录。只读，且只返回在售商品
                        // （由 StorefrontService 保证，不靠这里的路径规则）。
                        // 单独占一段 /storefront/ 而不是在 /api/commerce/products 上开口子，
                        // 是为了让这条 permitAll 的边界一眼可见，不与下面的商户侧路径在前缀上纠缠。
                        .requestMatchers(HttpMethod.GET, "/api/commerce/storefront/**").permitAll()
                        // 易支付的服务端异步通知：渠道调用不带登录态，安全性由报文签名保证
                        // （PaymentService 验签），不由会话保证。必须排在 /api/commerce/** 之前。
                        .requestMatchers("/api/commerce/payments/epay/notify").permitAll()
                        // 商城其余部分：入驻申请与商户经营需登录。商户范围内的授权不靠角色，
                        // 而是看这家店的店主（commerce.merchant.owner_user_id）是不是当前用户——角色隔离不了商户 A 与 B 的数据。
                        .requestMatchers("/api/commerce/**").authenticated()

                        .requestMatchers(HttpMethod.POST, "/api/content/articles").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/content/articles/*").authenticated()
                        // 作者删除作品、放弃修订稿
                        .requestMatchers(HttpMethod.DELETE, "/api/content/articles/*", "/api/content/articles/*/revision").authenticated()
                        .requestMatchers("/api/interaction/**").authenticated()
                        .requestMatchers("/api/collections/**").authenticated()

                        // 论坛：浏览公开，发帖/回帖/点赞需登录
                        .requestMatchers(HttpMethod.GET, "/api/forum/**").permitAll()
                        .requestMatchers("/api/forum/**").authenticated()

                        // 举报：必须登录才能提交
                        .requestMatchers("/api/moderation/**").authenticated()

                        // User profile reads are public, while self-service and follow writes require login.
                        .requestMatchers("/api/users/me", "/api/users/me/**").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/users/*/follow").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/users/*/follow").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/users/**").permitAll()

                        // 系统商城的货架与别人穿着的装扮对游客开放，只读；买与穿戴在 /api/users/me/decorations，上面已要求登录
                        .requestMatchers(HttpMethod.GET, "/api/decorations/**").permitAll()

                        // Growth levels are public; calendar, stats and sign-in are account-specific.
                        .requestMatchers(HttpMethod.GET, "/api/growth/levels").permitAll()
                        .requestMatchers("/api/growth/signin", "/api/growth/signin/**", "/api/growth/stats").authenticated()

                        .requestMatchers(HttpMethod.POST, "/api/content/**").authenticated()
                        .anyRequest().denyAll()
                )
                .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin()))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(cookieCsrfFilter, JwtAuthenticationFilter.class)
                .addFilterAfter(new MaintenanceModeFilter(runtimeSettings), JwtAuthenticationFilter.class)
                .addFilterAfter(new GuestBrowseAccessFilter(runtimeSettings), MaintenanceModeFilter.class)
                .addFilterAfter(new FeatureModuleAccessFilter(runtimeSettings), GuestBrowseAccessFilter.class);

        return http.build();
    }
}
