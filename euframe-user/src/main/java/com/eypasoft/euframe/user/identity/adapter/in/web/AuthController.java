package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.common.security.ClientIpResolver;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginRequest;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginResponse;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.QqBindRequest;
import com.eypasoft.euframe.user.identity.application.QqOAuthService;
import com.eypasoft.euframe.user.identity.application.AuthService;
import com.eypasoft.euframe.user.identity.application.LoginResult;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    /**
     * Cookie 名要跟 [JwtAuthenticationFilter#AUTH_COOKIE_NAME](../../../../../../../../../../euframe-server/src/main/java/com/eypasoft/euframe/config/JwtAuthenticationFilter.java) 保持一致。
     */
    public static final String AUTH_COOKIE_NAME = "euframe_token";

    /** Cookie 有效期：与 JwtUtil 里 token 过期时间对齐，单位秒 */
    private static final long AUTH_COOKIE_MAX_AGE = 7L * 24 * 60 * 60; // 7 天

    private final AuthService authService;
    private final JwtUtil jwtUtil;
    private final TokenBlacklistService tokenBlacklist;
    private final RateLimiter rateLimiter;
    private final QqOAuthService qqOAuthService;
    private final ClientIpResolver clientIpResolver;

    /**
     * 生产建议设置为 true（仅 https 下传输）；本地 docker / dev 关闭以便 http 调试。
     * 在 application.yml 里 `app.security.cookie-secure: true` 打开。
     */
    private final boolean cookieSecure;

    public AuthController(
            AuthService authService,
            JwtUtil jwtUtil,
            TokenBlacklistService tokenBlacklist,
            RateLimiter rateLimiter,
            QqOAuthService qqOAuthService,
            ClientIpResolver clientIpResolver,
            @Value("${app.security.cookie-secure:false}") boolean cookieSecure
    ) {
        this.authService = authService;
        this.jwtUtil = jwtUtil;
        this.tokenBlacklist = tokenBlacklist;
        this.rateLimiter = rateLimiter;
        this.qqOAuthService = qqOAuthService;
        this.clientIpResolver = clientIpResolver;
        this.cookieSecure = cookieSecure;
    }

    @PostMapping("/register")
    public Result<LoginResponse> register(@Valid @RequestBody RegisterRequest request,
                                          HttpServletRequest httpRequest) {
        // IP 限流：同一 IP 1 小时最多注册 10 个账号，防止批量注册滥用
        String ip = clientIpResolver.resolve(httpRequest);
        if (!rateLimiter.tryAcquire("auth:register:ip:" + ip, 10, 3600)) {
            throw new BusinessException(429, "注册过于频繁，请稍后再试");
        }
        AuthService.RegisteredAccount user = authService.register(request);
        LoginResponse response = new LoginResponse();
        response.setId(user.id());
        response.setUsername(user.username());
        response.setNickname(user.nickname());
        response.setAvatar(user.avatar());
        return Result.success(response, "注册成功，快去登录吧！");
    }

    /**
     * 浏览器登录：长期 JWT 仅写入 HttpOnly cookie，响应体只返回用户摘要。
     * 非浏览器 token 能力如需保留，必须使用独立且显式的 endpoint/契约。
     */
    @PostMapping("/login")
    public Result<LoginResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse response
    ) {
        // 双维度限流：
        //   1) 同一 IP 1 分钟最多 15 次登录尝试 —— 拦肉鸡 / 单机暴力破解
        //   2) 同一账号 1 分钟最多 5 次失败请求 —— 拦分布式撞库（不同 IP 怼同一账号）
        // 注意：账号维度计数即使登录成功也增加，是有意为之 —— 攻击者可能用 1-2 次正确登录
        // 间隔大量错误尝试来"重置"统计，固定窗口下计数即使登录成功也要保留。
        String ip = clientIpResolver.resolve(httpRequest);
        if (!rateLimiter.tryAcquire("auth:login:ip:" + ip, 15, 60)) {
            throw new BusinessException(429, "登录过于频繁，请稍后再试");
        }
        String account = request.getAccount();
        if (account != null && !account.isBlank()
                && !rateLimiter.tryAcquire("auth:login:acc:" + account.toLowerCase(), 5, 60)) {
            throw new BusinessException(429, "登录过于频繁，请稍后再试");
        }
        LoginResult login = authService.login(request);
        response.addHeader(HttpHeaders.SET_COOKIE, buildAuthCookie(login.token(), AUTH_COOKIE_MAX_AGE).toString());
        return Result.success(login.response(), "登录成功");
    }

    /**
     * 登出：清掉 token cookie + 把当前 token 的 jti 加入服务端黑名单。
     *
     * 安全意义：仅删 cookie 不够——攻击者如果之前已经偷过这条 cookie（XSS 偷不到 HttpOnly
     * 但 server log / 中间代理日志可能泄漏），即便用户 logout 也能继续用最长 7 天。加入
     * jti 黑名单后，filter 会拒绝任何携带这条 jti 的请求，吊销立即生效。
     */
    @PostMapping("/logout")
    public Result<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        // 拿到当前 cookie / 头里的 token，登记黑名单
        String token = readCurrentToken(request);
        if (token != null) {
            try {
                String jti = jwtUtil.extractJti(token);
                long exp = jwtUtil.extractExpirationMillis(token);
                tokenBlacklist.revoke(jti, exp);
            } catch (Exception ignored) {
                // 解析失败的 token 不需要吊销——本来就没法用
            }
        }
        response.addHeader(HttpHeaders.SET_COOKIE, buildAuthCookie("", 0).toString());
        return Result.success(null, "已退出登录");
    }

    private String readCurrentToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (AUTH_COOKIE_NAME.equals(c.getName())) {
                    String v = c.getValue();
                    if (v != null && !v.isEmpty()) return v;
                }
            }
        }
        String h = request.getHeader("Authorization");
        if (h != null && h.startsWith("Bearer ")) return h.substring(7);
        return null;
    }

    /**
     * 颁发短期 WebSocket 鉴权 ticket。
     *
     * 为什么需要：HttpOnly cookie 浏览器 JS 读不到，但 STOMP 子协议建连时
     * 又必须把 token 放进 Authorization 头里。我们没法把长期 token 暴露给 JS
     * （那就是 XSS 攻击面），所以登录后用户调一次这个端点拿一张**5 分钟有效**的 ticket，
     * 仅用于 WS 握手。即便 ticket 泄露，5 分钟后也作废。
     *
     * 鉴权来源：cookie（已经登录的用户才能拿 ticket）。filter 已经把 user 注入 SecurityContext。
     */
    @PostMapping("/ws-ticket")
    public Result<Map<String, String>> issueWebSocketTicket() {
        Object principal = SecurityContextHolder.getContext().getAuthentication() != null
                ? SecurityContextHolder.getContext().getAuthentication().getPrincipal()
                : null;
        if (!(principal instanceof AuthenticatedAccount user)) {
            return Result.error(401, "未登录");
        }
        String ticket = jwtUtil.generateShortLivedTicket(
                user.getId(), user.getTokenVersion() == null ? 0L : user.getTokenVersion()
        );
        return Result.success(Map.of("ticket", ticket));
    }

    @GetMapping("/qq/start")
    public ResponseEntity<Void> qqStart(@RequestParam(required = false) String returnTo) {
        return ResponseEntity.status(302).location(URI.create(qqOAuthService.authorizationUrl(returnTo))).build();
    }

    @GetMapping("/qq/callback")
    public ResponseEntity<Void> qqCallback(@RequestParam String code, @RequestParam String state, HttpServletResponse response) {
        QqOAuthService.CallbackResult result = qqOAuthService.callback(code, state);
        if (result.login() != null) {
            response.addHeader(HttpHeaders.SET_COOKIE, buildAuthCookie(result.login().token(), AUTH_COOKIE_MAX_AGE).toString());
            return ResponseEntity.status(302).location(URI.create(result.returnTo())).build();
        }
        String target = "/auth/qq/bind?ticket=" + URLEncoder.encode(result.ticket(), StandardCharsets.UTF_8)
                + "&returnTo=" + URLEncoder.encode(result.returnTo(), StandardCharsets.UTF_8);
        return ResponseEntity.status(302).location(URI.create(target)).build();
    }

    @PostMapping("/qq/bind")
    public Result<LoginResponse> qqBind(@Valid @RequestBody QqBindRequest request, HttpServletRequest httpRequest, HttpServletResponse response) {
        String ip = clientIpResolver.resolve(httpRequest);
        if (!rateLimiter.tryAcquire("auth:qq:bind:ip:" + ip, 10, 300)
                || !rateLimiter.tryAcquire("auth:qq:bind:acc:" + request.getAccount().toLowerCase(), 5, 300)) {
            throw new BusinessException(429, "操作过于频繁，请稍后再试");
        }
        LoginResult login = qqOAuthService.bind(request.getTicket(), request.getAccount(), request.getPassword());
        response.addHeader(HttpHeaders.SET_COOKIE, buildAuthCookie(login.token(), AUTH_COOKIE_MAX_AGE).toString());
        return Result.success(login.response(), "绑定并登录成功");
    }

    private ResponseCookie buildAuthCookie(String value, long maxAgeSeconds) {
        return ResponseCookie.from(AUTH_COOKIE_NAME, value)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                // path=/：浏览器对站点根路径下所有请求都自动携带 cookie。
                //
                // 历史教训：早先收紧到 path=/api 想"前端静态资源不带 cookie 缩小作用域"，
                // 但 Nuxt SSR 期 nitro 替浏览器 SSR 渲染 /account /user/{id} 等页面时，
                // 这些页面级请求路径不在 /api 下 → 浏览器不发 cookie → SSR 收不到登录态 →
                // SSR 返回的 HTML 是匿名状态 → 用户**刷新页面就掉登录**。
                //
                // path=/api 带来的"减少 cookie 传输"收益是字节级别的（cookie 才几十字节），
                // 但代价是 SSR 登录态错位的 P0 体验 bug。HttpOnly + Secure + SameSite=Lax
                // 才是真正的安全屏障——path 收紧不增加安全性。回归业界默认 path=/，
                // 跟 GitHub / Twitter / 几乎所有现代站点一致。
                //
                // 注意：logout 清 cookie 时也用同一个 path，否则浏览器认为是另一条 cookie。
                .path("/")
                .maxAge(maxAgeSeconds)
                .build();
    }
}
