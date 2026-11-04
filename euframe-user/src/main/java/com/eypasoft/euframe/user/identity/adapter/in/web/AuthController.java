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
import com.eypasoft.euframe.user.identity.application.RefreshSessionService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import jakarta.validation.constraints.Pattern;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    /**
     * Cookie 名要跟 euframe-server 里 JwtAuthenticationFilter#AUTH_COOKIE_NAME 保持一致。
     */
    public static final String AUTH_COOKIE_NAME = "euframe_token";
    /** 刷新令牌 cookie（B6）：与 access cookie 分开，path 限定 /api/auth，缩小暴露面。 */
    public static final String REFRESH_COOKIE_NAME = "euframe_refresh";
    /**
     * 会话存在性提示 cookie（B6）：非 HttpOnly、无任何敏感值，仅标记"浏览器里有刷新会话"。
     * SSR 渲染为匿名（access 过期）时，客户端据此先静默刷新再取会话，恢复登录态展示。
     */
    public static final String SESSION_HINT_COOKIE_NAME = "euframe_session_hint";
    private static final String QQ_STATE_COOKIE_NAME = "euframe_qq_state";

    /** Cookie 有效期：与 JwtUtil 里 token 过期时间对齐，单位秒 */
    private static final long AUTH_COOKIE_MAX_AGE = 7L * 24 * 60 * 60; // 7 天

    private final AuthService authService;
    private final JwtUtil jwtUtil;
    private final TokenBlacklistService tokenBlacklist;
    private final RateLimiter rateLimiter;
    private final QqOAuthService qqOAuthService;
    private final ClientIpResolver clientIpResolver;
    private final RefreshSessionService refreshSessions;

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
            RefreshSessionService refreshSessions,
            @Value("${app.security.cookie-secure:false}") boolean cookieSecure
    ) {
        this.authService = authService;
        this.jwtUtil = jwtUtil;
        this.tokenBlacklist = tokenBlacklist;
        this.rateLimiter = rateLimiter;
        this.qqOAuthService = qqOAuthService;
        this.clientIpResolver = clientIpResolver;
        this.refreshSessions = refreshSessions;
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

    /** 注册前发邮箱验证码：同一 IP 一小时最多 10 次，同一邮箱的频率由验证码服务再管一道 */
    @PostMapping("/register/email-code")
    public Result<Void> sendRegistrationCode(@Valid @RequestBody EmailCodeRequest request, HttpServletRequest httpRequest) {
        String ip = clientIpResolver.resolve(httpRequest);
        if (!rateLimiter.tryAcquire("auth:register-code:ip:" + ip, 10, 3600)) {
            throw new BusinessException(429, "获取验证码过于频繁，请稍后再试");
        }
        authService.sendRegistrationCode(request.email());
        return Result.success(null, "验证码已发送，请查收邮件");
    }

    public record EmailCodeRequest(
            @NotBlank(message = "邮箱不能为空")
            @Email(message = "邮箱格式不正确")
            @Size(max = 100, message = "邮箱过长") String email
    ) { }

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
        writeSessionCookies(response, login);
        return Result.success(login.response(), "登录成功");
    }

    /**
     * 刷新访问令牌（B6）：用 HttpOnly 刷新 cookie 换新 access + 轮换后的刷新令牌。
     *
     * 端点匿名可达（access 已过期时拿不到认证态）；CSRF 由 CookieCsrfFilter 的
     * X-EUFrame-CSRF 头防线覆盖——刷新 cookie 也是 cookie 认证面。
     * 旧令牌重用会被 RefreshSessionService 撤销整个 family 并返回 40102，
     * 客户端据此丢弃会话重新登录；拒绝响应同时清除提示 cookie，
     * 避免客户端 boot 恢复反复撞无效刷新。
     */
    @PostMapping("/refresh")
    public Result<Map<String, Object>> refresh(HttpServletRequest httpRequest, HttpServletResponse response) {
        String ip = clientIpResolver.resolve(httpRequest);
        if (!rateLimiter.tryAcquire("auth:refresh:ip:" + ip, 30, 60)) {
            throw new BusinessException(429, "刷新过于频繁，请稍后再试");
        }
        String presented = readCookie(httpRequest, REFRESH_COOKIE_NAME);
        if (presented == null) {
            clearSessionHint(response);
            throw new BusinessException(RefreshSessionService.REFRESH_REJECTED_CODE, "登录状态已失效，请重新登录");
        }
        try {
            // token_version 以数据库当前值为准：改密/封禁后旧会话的刷新立即失效。
            RefreshSessionService.RotatedSession rotated =
                    refreshSessions.rotate(presented);
            String accessToken = jwtUtil.generateToken(rotated.userId(), rotated.tokenVersion(), rotated.next().sessionId());
            writeAccessCookie(response, accessToken);
            writeRefreshCookie(response, rotated.next());
            // refreshed 字段是给客户端的显式契约；拒绝路径以 40102 业务码抛出，不进本分支。
            return Result.success(Map.of("refreshed", true), null);
        } catch (BusinessException rejection) {
            if (rejection.getCode() != null && rejection.getCode() == RefreshSessionService.REFRESH_REJECTED_CODE) {
                clearSessionHint(response);
            }
            throw rejection;
        }
    }

    private void clearSessionHint(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, buildHintCookie(0).toString());
    }

    /**
     * 登出：清掉两个会话 cookie + 撤销整个刷新会话 family + 把当前 access jti 加黑名单。
     *
     * 安全意义：仅删 cookie 不够——攻击者如果之前已经偷过这条 cookie（XSS 偷不到 HttpOnly
     * 但 server log / 中间代理日志可能泄漏），即便用户 logout 也能继续用最长 7 天。B6 起
     * logout 撤销的是整个 family：同族已轮换出的所有历史令牌与派生会话一并失效，
     * 比单 jti 黑名单覆盖面更完整。
     */
    @PostMapping("/logout")
    public Result<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        String refreshToken = readCookie(request, REFRESH_COOKIE_NAME);
        try {
            if (refreshToken != null) refreshSessions.revokeByRefreshToken(refreshToken);
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedAccount account
                    && account.getSessionId() != null) {
                refreshSessions.revokeByAccessSession(account.getId(), account.getSessionId());
            }
            String token = readCurrentToken(request);
            if (token != null) {
                String jti = null;
                long expiresAt = 0;
                try {
                    jti = jwtUtil.extractJti(token);
                    expiresAt = jwtUtil.extractExpirationMillis(token);
                } catch (io.jsonwebtoken.JwtException | IllegalArgumentException invalid) {
                    // An invalid/expired token cannot authenticate; infrastructure failures
                    // are intentionally outside this catch and must not report success.
                }
                if (jti != null) tokenBlacklist.revoke(jti, expiresAt);
            }
        } catch (RuntimeException unavailable) {
            throw new BusinessException(503, "会话撤销暂不可用，请重试退出登录");
        }
        response.addHeader(HttpHeaders.SET_COOKIE, buildAuthCookie("", 0).toString());
        response.addHeader(HttpHeaders.SET_COOKIE, buildRefreshCookie("", 0).toString());
        response.addHeader(HttpHeaders.SET_COOKIE, buildHintCookie(0).toString());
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
                user.getId(), user.getTokenVersion() == null ? 0L : user.getTokenVersion(), user.getSessionId()
        );
        return Result.success(Map.of("ticket", ticket));
    }

    @GetMapping("/qq/start")
    public ResponseEntity<Void> qqStart(@RequestParam(required = false) String returnTo, HttpServletResponse response) {
        String authorizationUrl = qqOAuthService.authorizationUrl(returnTo);
        String state = org.springframework.web.util.UriComponentsBuilder.fromUriString(authorizationUrl)
                .build().getQueryParams().getFirst("state");
        if (state == null || state.isBlank()) throw new IllegalStateException("OAuth state is missing");
        response.addHeader(HttpHeaders.SET_COOKIE, qqStateCookie(state, 300).toString());
        return ResponseEntity.status(302).location(URI.create(authorizationUrl)).build();
    }

    @GetMapping("/qq/callback")
    public ResponseEntity<Void> qqCallback(@RequestParam String code, @RequestParam String state,
                                         HttpServletRequest request, HttpServletResponse response) {
        String expected = readCookie(request, QQ_STATE_COOKIE_NAME);
        if (state.length() > 128 || expected == null || !java.security.MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), state.getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException(400, "登录请求已失效，请重新发起 QQ 登录");
        }
        QqOAuthService.CallbackResult result = qqOAuthService.callback(code, state);
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Cache-Control", "no-store");
        if (result.loginTicket() != null) {
            String target = "/auth/qq/complete?ticket=" + URLEncoder.encode(result.loginTicket(), StandardCharsets.UTF_8)
                    + "&returnTo=" + URLEncoder.encode(result.returnTo(), StandardCharsets.UTF_8);
            return ResponseEntity.status(302).location(URI.create(target)).build();
        }
        response.addHeader(HttpHeaders.SET_COOKIE, qqStateCookie("", 0).toString());
        String target = "/auth/qq/bind?ticket=" + URLEncoder.encode(result.ticket(), StandardCharsets.UTF_8)
                + "&returnTo=" + URLEncoder.encode(result.returnTo(), StandardCharsets.UTF_8);
        return ResponseEntity.status(302).location(URI.create(target)).build();
    }

    @PostMapping("/qq/complete")
    public Result<LoginResponse> qqComplete(@Valid @RequestBody QqCompleteRequest command,
                                            HttpServletRequest request, HttpServletResponse response) {
        LoginResult login = qqOAuthService.completeLogin(command.ticket(), readCookie(request, QQ_STATE_COOKIE_NAME));
        response.addHeader(HttpHeaders.SET_COOKIE, qqStateCookie("", 0).toString());
        writeSessionCookies(response, login);
        return Result.success(login.response());
    }

    record QqCompleteRequest(@NotBlank
                             @Pattern(regexp = "[a-f0-9]{64}") String ticket) { }

    @PostMapping("/qq/bind")
    public Result<LoginResponse> qqBind(@Valid @RequestBody QqBindRequest request, HttpServletRequest httpRequest, HttpServletResponse response) {
        String ip = clientIpResolver.resolve(httpRequest);
        if (!rateLimiter.tryAcquire("auth:qq:bind:ip:" + ip, 10, 300)
                || !rateLimiter.tryAcquire("auth:qq:bind:acc:" + request.getAccount().toLowerCase(), 5, 300)) {
            throw new BusinessException(429, "操作过于频繁，请稍后再试");
        }
        LoginResult login = qqOAuthService.bind(request.getTicket(), request.getAccount(), request.getPassword());
        writeSessionCookies(response, login);
        return Result.success(login.response(), "绑定并登录成功");
    }

    /** 登录/绑定/QQ 回调的统一出口：access 与刷新令牌各写一条 HttpOnly cookie。 */
    private void writeSessionCookies(HttpServletResponse response, LoginResult login) {
        writeAccessCookie(response, login.token());
        writeRefreshCookie(response, login.refresh());
    }

    private void writeAccessCookie(HttpServletResponse response, String accessToken) {
        response.addHeader(HttpHeaders.SET_COOKIE,
                buildAuthCookie(accessToken, AUTH_COOKIE_MAX_AGE).toString());
    }

    private void writeRefreshCookie(HttpServletResponse response, RefreshSessionService.IssuedSession refresh) {
        long maxAge = Math.max(1, Duration.between(Instant.now(), refresh.expiresAt()).toSeconds());
        response.addHeader(HttpHeaders.SET_COOKIE,
                buildRefreshCookie(refresh.cookieValue(), maxAge).toString());
        // 提示 cookie 与刷新令牌同寿命：客户端 boot 时"SSR 匿名 + 有提示"→ 静默恢复。
        response.addHeader(HttpHeaders.SET_COOKIE,
                buildHintCookie(maxAge).toString());
    }

    private ResponseCookie buildHintCookie(long maxAgeSeconds) {
        return ResponseCookie.from(SESSION_HINT_COOKIE_NAME, "1")
                .httpOnly(false) // 刻意可读：值无敏感信息，只是"存在刷新会话"的标记
                .secure(cookieSecure)
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAgeSeconds)
                .build();
    }

    private ResponseCookie qqStateCookie(String value, long maxAge) {
        return ResponseCookie.from(QQ_STATE_COOKIE_NAME, value).httpOnly(true).secure(cookieSecure)
                .sameSite("Lax").path("/api/auth/qq").maxAge(maxAge).build();
    }

    private String readCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                String value = cookie.getValue();
                return value == null || value.isEmpty() ? null : value;
            }
        }
        return null;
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

    /**
     * 刷新令牌 cookie（B6）。与 access cookie 的差异：
     * - path 限定 /api/auth——只有认证端点会携带，缩小刷新令牌的传输面；
     *   access cookie 必须保持 path=/（SSR 页面请求需要登录态，见上），两者不能混用。
     * - maxAge 与服务端 auth_session.expires_at 对齐，过期后浏览器自行删除。
     */
    private ResponseCookie buildRefreshCookie(String value, long maxAgeSeconds) {
        return ResponseCookie.from(REFRESH_COOKIE_NAME, value)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path("/api/auth")
                .maxAge(maxAgeSeconds)
                .build();
    }
}
