package com.eypasoft.euframe.config;

import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.util.AntPathMatcher;

import java.util.Arrays;
import java.util.List;

/** Ordered business URL policy. The security chain and the first-party API description use the same rule order. */
final class BusinessApiAccess {
    enum Access { PUBLIC, USER, EDITOR, ADMIN }
    private record Rule(HttpMethod method, Access access, String... paths) { }
    private static final AntPathMatcher MATCHER = new AntPathMatcher();
    private static final List<Rule> RULES = List.of(
            // Embedded asset URLs are durable binary resources stored in published content.
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/media/*/content"),
            new Rule(HttpMethod.HEAD, Access.PUBLIC, "/api/v1/media/*/content"),
            new Rule(HttpMethod.POST, Access.PUBLIC, "/api/v1/media/*/grants"),
            new Rule(null, Access.PUBLIC, "/actuator/health", "/actuator/health/**"),
            new Rule(null, Access.ADMIN, "/actuator/**"),
            // Springdoc / Swagger 端点放行；生产环境可在 application.yml 关掉 springdoc 自身。
            new Rule(null, Access.PUBLIC, "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html"),
            // ws-ticket 必须已登录（短期票据换取）。
            // logout 匿名可达：access 过期时请求没有认证态，撤销会话 family
            // 依赖刷新 cookie 而非认证——否则过期会话无法真正登出（family 残活 30 天）。
            new Rule(null, Access.USER, "/api/v1/auth/socket/ticket", "/api/v1/auth/sessions", "/api/v1/auth/sessions/**"),
            // refresh 匿名可达：access 过期时请求没有认证态，身份来自刷新 cookie
            new Rule(null, Access.PUBLIC, "/api/v1/auth/login", "/api/v1/auth/register", "/api/v1/auth/refresh", "/api/v1/auth/logout",
                    "/api/v1/auth/qq/start", "/oauth/qq/callback", "/api/v1/auth/qq/bind", "/api/v1/auth/qq/complete"),
            // 注册前的邮箱验证码与找回密码：都是还没登录的人用，靠验证码与限流把关
            new Rule(HttpMethod.POST, Access.PUBLIC, "/api/v1/auth/register/code", "/api/v1/auth/password/reset",
                    "/api/v1/auth/password/reset/code"),
            new Rule(null, Access.PUBLIC, "/api/v1/search/**"),
            new Rule(HttpMethod.GET, Access.USER, "/api/v1/content/articles/*/edit"),
            // 小说章节：读一章公开（走下方的 GET /api/v1/content/articles/**），作者编辑时按章加载正文要登录
            new Rule(HttpMethod.GET, Access.USER, "/api/v1/content/articles/*/chapters/*/edit"),
            // 小说阅读进度为登录用户私有状态，必须排在公开 GET /api/v1/content/articles/** 之前
            new Rule(HttpMethod.GET, Access.USER, "/api/v1/content/articles/*/reading/progress"),
            new Rule(HttpMethod.GET, Access.USER, "/api/v1/content/authors/me/articles"),
            new Rule(null, Access.USER, "/api/v1/content/creator/**"),
            // The catalog root and lookup endpoint expose an owner's private media inventory.
            new Rule(HttpMethod.GET, Access.USER, "/api/v1/media", "/api/v1/media/lookup"),
            new Rule(HttpMethod.PATCH, Access.USER, "/api/v1/media/*"),
            new Rule(HttpMethod.DELETE, Access.USER, "/api/v1/media/*"),
            new Rule(HttpMethod.POST, Access.USER, "/api/v1/media/batch/delete"),
            // 上传会话状态/分片列表是所有者私有资源，必须先于公开 GET /api/v1/content/** 匹配。
            new Rule(null, Access.USER, "/api/v1/media/uploads", "/api/v1/media/uploads/**"),
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/media/session"),
            new Rule(HttpMethod.GET, Access.USER, "/api/v1/content/games/links/*", "/api/v1/forum/topics/mine",
                    "/api/v1/forum/topics/favorites", "/api/v1/forum/moderation/queue"),
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/content/articles/**"),
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/content/feed"),
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/content/videos/episodes/*/danmaku"),
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/interaction/articles/*/comments"),
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/interaction/articles/*/comments/*/replies"),
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/interaction/articles/*/comments/*/thread"),
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/interaction/articles/*/status"),
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/interaction/users/*/comments"),
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/collections/users/*/articles"),
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/content/**"),
            // 关注动态与推荐关注都按查看者的关注关系计算，游客没有可看的东西。
            new Rule(HttpMethod.GET, Access.USER, "/api/v1/feed/following", "/api/v1/feed/following/**"),
            // 首页「推荐」游客也能看（热度排序），详情页「相关推荐」与查看者无关、游客也能看；
            // 只放行这两路 GET，隐私开关、不感兴趣、兴趣、画像等子路径都要登录。
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/recommendations", "/api/v1/recommendations/related/*"),
            new Rule(null, Access.USER, "/api/v1/recommendations/**"),
            // 浏览历史只有「我的」：上报、翻看、删除都要登录。
            new Rule(null, Access.USER, "/api/v1/me/history", "/api/v1/me/history/**"),
            // 公开站点设置（功能模块开关 / 站点信息 / 公告）与首次建站一次性初始化向导
            new Rule(HttpMethod.POST, Access.PUBLIC, "/api/v1/system/bootstrap"),
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/system/**"),
            new Rule(null, Access.PUBLIC, "/api/ws/**"),
            // 高敏感管理：仅 ADMIN
            // - 改用户密码 / 角色 / 资金调整 都属于"能撼动业务核心"的操作
            new Rule(HttpMethod.POST, Access.ADMIN, "/api/v1/admin/users/*/wallet"),
            // - 授予/撤销内容分级通行证与改角色同级敏感（扩大他人可见内容范围）。
            //   必须排在下方 /api/v1/admin/users/** 的 EDITOR 规则之前——matcher 顺序敏感
            new Rule(HttpMethod.POST, Access.ADMIN, "/api/v1/admin/users/*/pass"),
            new Rule(HttpMethod.DELETE, Access.ADMIN, "/api/v1/admin/users/*/pass"),
            new Rule(HttpMethod.POST, Access.ADMIN, "/api/v1/admin/growth/users/*/adjust"),
            // 基础设施凭据只允许超级管理员；站点与运营配置由控制器继续按配置键、字段做细粒度授权。
            new Rule(null, Access.ADMIN, "/api/v1/admin/system/storage/**",
                    "/api/v1/admin/system/mail/**",
                    "/api/v1/admin/system/uploads/**"),
            new Rule(null, Access.EDITOR, "/api/v1/admin/system/**"),
            // 内容审核：EDITOR 即可（管理员自动包含 EDITOR 权限，依赖 RoleHierarchy）
            new Rule(null, Access.EDITOR, "/api/v1/admin/content/**"),
            // 论坛管理（版块/审核/处置）：EDITOR 即可
            // 版主任免及申请包含授权能力，必须先于论坛的 EDITOR 规则。
            new Rule(null, Access.ADMIN, "/api/v1/admin/forum/boards/*/moderators",
                    "/api/v1/admin/forum/boards/*/moderators/**",
                    "/api/v1/admin/forum/moderators/applications",
                    "/api/v1/admin/forum/moderators/applications/**"),
            new Rule(null, Access.EDITOR, "/api/v1/admin/forum/**"),
            // 举报中心（跨域：作品/帖子/回复/评论/用户）：EDITOR 即可
            new Rule(null, Access.EDITOR, "/api/v1/admin/reports/**"),
            // 处罚申诉审核：与举报及禁言处置同级，EDITOR 即可
            new Rule(null, Access.EDITOR, "/api/v1/admin/moderation/**"),
            // 评论管理：用户发的内容，EDITOR 即可
            new Rule(null, Access.EDITOR, "/api/v1/admin/comments", "/api/v1/admin/comments/**"),
            // 推荐效果与兴趣引导选项同属内容运营：EDITOR 即可（控制器同为 EDITOR）
            new Rule(null, Access.EDITOR, "/api/v1/admin/recommendation/**"),
            // 商品评价是买家发的内容，屏蔽与评论管理同级：EDITOR 即可；必须先于下方商城的 ADMIN 规则
            new Rule(null, Access.EDITOR, "/api/v1/admin/commerce/evaluations", "/api/v1/admin/commerce/evaluations/**"),
            // 入驻审核会开出商户、赋予经营能力，属授权类操作，限 ADMIN。
            // 必须排在下方 /api/v1/admin/** 之前——matcher 顺序敏感。
            new Rule(null, Access.ADMIN, "/api/v1/admin/commerce/**"),
            new Rule(null, Access.EDITOR, "/api/v1/admin/dashboard/**"),
            new Rule(null, Access.EDITOR, "/api/v1/admin/users/**"),
            // 其它管理后台路径：ADMIN 起步
            new Rule(null, Access.ADMIN, "/api/v1/admin/**"),
            new Rule(null, Access.USER, "/api/v1/messages/**"),
            // 店面对游客开放：逛商城不该先要求登录。只读，且只返回在售商品
            // （由 StorefrontService 保证，不靠这里的路径规则）。
            // 单独占一段 /storefront/ 而不是在 /api/v1/commerce/products 上开口子，
            // 是为了让这条 permitAll 的边界一眼可见，不与下面的商户侧路径在前缀上纠缠。
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/commerce/storefront/**"),
            // 易支付的服务端异步通知：渠道调用不带登录态，安全性由报文签名保证
            // （PaymentService 验签），不由会话保证。必须排在 /api/v1/commerce/** 之前。
            new Rule(null, Access.PUBLIC, "/api/commerce/payments/epay/notify"),
            // 移动端系统浏览器一次性支付跳转入口：凭短期一次性票据兑换已签名表单，
            // 系统浏览器不带应用会话；必须排在 /api/v1/commerce/** 之前。
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/commerce/payments/launch/*"),
            // 商城其余部分：入驻申请与商户经营需登录。商户范围内的授权不靠角色，
            // 而是看这家店的店主（commerce.merchant.owner_user_id）是不是当前用户——角色隔离不了商户 A 与 B 的数据。
            new Rule(null, Access.USER, "/api/v1/commerce/**"),
            new Rule(HttpMethod.POST, Access.USER, "/api/v1/content/articles"),
            new Rule(HttpMethod.PUT, Access.USER, "/api/v1/content/articles/*", "/api/v1/content/articles/*/reading/progress"),
            // 作者删除作品、放弃修订稿
            new Rule(HttpMethod.DELETE, Access.USER, "/api/v1/content/articles/*", "/api/v1/content/articles/*/revision"),
            new Rule(null, Access.USER, "/api/v1/interaction/**"),
            new Rule(null, Access.USER, "/api/v1/collections", "/api/v1/collections/**"),
            // 论坛：浏览公开，发帖/回帖/点赞需登录
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/forum/**"),
            new Rule(null, Access.USER, "/api/v1/forum/**"),
            // 举报：必须登录才能提交
            new Rule(null, Access.USER, "/api/v1/moderation/**"),
            // User profile reads are public, while self-service and follow writes require login.
            new Rule(null, Access.USER, "/api/v1/me/profile", "/api/v1/me/**"),
            new Rule(HttpMethod.PUT, Access.USER, "/api/v1/users/*/follow"),
            new Rule(HttpMethod.DELETE, Access.USER, "/api/v1/users/*/follow"),
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/users/**"),
            // 系统商城的货架与别人穿着的装扮对游客开放，只读；买与穿戴在 /api/v1/me/decorations，上面已要求登录
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/decorations/**"),
            // Growth levels are public; calendar, stats, experience logs and sign-in are account-specific.
            new Rule(HttpMethod.GET, Access.PUBLIC, "/api/v1/growth/levels"),
            new Rule(null, Access.USER, "/api/v1/growth/signin", "/api/v1/growth/signin/**",
                    "/api/v1/growth/stats", "/api/v1/growth/experience"),
            new Rule(HttpMethod.POST, Access.USER, "/api/v1/content/**"));

    private BusinessApiAccess() { }

    static void configure(AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry auth) {
        for (Rule rule : RULES) {
            var routes = rule.method() == null ? auth.requestMatchers(rule.paths()) : auth.requestMatchers(rule.method(), rule.paths());
            switch (rule.access()) {
                case PUBLIC -> routes.permitAll();
                case USER -> routes.authenticated();
                case EDITOR, ADMIN -> routes.hasRole(rule.access().name());
            }
        }
    }

    static Access forOperation(HttpMethod method, String path) {
        return RULES.stream().filter(rule -> rule.method() == null || rule.method() == method)
                .filter(rule -> Arrays.stream(rule.paths()).anyMatch(pattern -> MATCHER.match(pattern, path)))
                .map(Rule::access).findFirst().orElse(null);
    }
}
