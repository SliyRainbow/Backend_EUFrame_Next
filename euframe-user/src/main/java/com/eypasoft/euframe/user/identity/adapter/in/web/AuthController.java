package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.security.RateLimiter;
import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.security.ClientIpResolver;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.ActiveSessionResponse;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginRequest;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginResponse;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.QqBindRequest;
import com.eypasoft.euframe.user.identity.application.port.in.QqOAuthUseCase;
import com.eypasoft.euframe.user.identity.application.port.in.AuthenticationUseCase;
import com.eypasoft.euframe.user.identity.application.LoginResult;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import jakarta.validation.constraints.Pattern;
import java.util.Locale;

@RestController
public class AuthController {

    /**
     * Cookie 名要跟 euframe-server 里 JwtAuthenticationFilter#AUTH_COOKIE_NAME 保持一致。
     */
    public static final String AUTH_COOKIE_NAME = "euframe_token";
    /** 刷新令牌 cookie：与 access cookie 分开，path 限定 /api/v1/auth，缩小暴露面。 */
    public static final String REFRESH_COOKIE_NAME = "euframe_refresh";
    /**
     * 会话存在性提示 cookie：非 HttpOnly、无任何敏感值，仅标记"浏览器里有刷新会话"。
     * SSR 渲染为匿名（access 过期）时，客户端据此先静默刷新再取会话，恢复登录态展示。
     */
    public static final String SESSION_HINT_COOKIE_NAME = "euframe_session_hint";
    private static final String QQ_STATE_COOKIE_NAME = "euframe_qq_state";

    /** Cookie 有效期与默认访问令牌寿命一致；后端仍独立校验令牌过期时间，单位秒。 */
    private static final long AUTH_COOKIE_MAX_AGE = 7L * 24 * 60 * 60; // 7 天

    private final AuthenticationUseCase authService;
    private final JwtUtil jwtUtil;
    private final TokenBlacklistService tokenBlacklist;
    private final RateLimiter rateLimiter;
    private final QqOAuthUseCase qqOAuthService;
    private final ClientIpResolver clientIpResolver;
    private final RefreshSessionUseCase refreshSessions;

    /** preview/prod 使用 Secure Cookie；dev 可显式关闭以支持本机 HTTP。 */
    private final boolean cookieSecure;

    public AuthController(
            AuthenticationUseCase authService,
            JwtUtil jwtUtil,
            TokenBlacklistService tokenBlacklist,
            RateLimiter rateLimiter,
            QqOAuthUseCase qqOAuthService,
            ClientIpResolver clientIpResolver,
            RefreshSessionUseCase refreshSessions,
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

    @PostMapping(value = "/api/v1/auth/register", produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<LoginResponse>> register(@Valid @RequestBody RegisterRequest request,
                                          HttpServletRequest httpRequest) {
        // IP 限流：同一 IP 1 小时最多注册 10 个账号，防止批量注册滥用
        String ip = clientIpResolver.resolve(httpRequest);
        if (!rateLimiter.tryAcquire("auth:register:ip:" + ip, 10, 3600)) {
            throw new BusinessException(429, "注册过于频繁，请稍后再试");
        }
        var user = authService.register(request.toCommand());
        LoginResponse response = new LoginResponse();
        response.setId(user.id());
        response.setUsername(user.username());
        response.setNickname(user.nickname());
        response.setAvatar(user.avatar());
        return ResponseEntity.created(URI.create("/api/v1/users/" + user.id()))
                .body(new ApiData<>(response));
    }

    /** 注册前发邮箱验证码：同一 IP 一小时最多 10 次，同一邮箱的频率由验证码服务再管一道 */
    @PostMapping("/api/v1/auth/register/code")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void sendRegistrationCode(@Valid @RequestBody EmailCodeRequest request, HttpServletRequest httpRequest) {
        String ip = clientIpResolver.resolve(httpRequest);
        if (!rateLimiter.tryAcquire("auth:register-code:ip:" + ip, 10, 3600)) {
            throw new BusinessException(429, "获取验证码过于频繁，请稍后再试");
        }
        authService.sendRegistrationCode(request.email());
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
    @PostMapping(value = "/api/v1/auth/login", produces = "application/json")
    public ApiData<LoginResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse response
    ) {
        PasswordLoginLimit.check(rateLimiter, clientIpResolver.resolve(httpRequest), request.getAccount());
        LoginResult login = authService.login(request.toCommand());
        writeSessionCookies(response, login);
        return new ApiData<>(LoginResponse.from(login.response()));
    }

    /**
     * 使用 HttpOnly 刷新 Cookie 轮换会话并签发新的访问令牌。
     *
     * <p>该入口不要求有效访问令牌，但受浏览器 CSRF 请求头校验保护。
     * 刷新令牌重用导致整族撤销并返回 auth.refresh_rejected；拒绝时清除会话提示 Cookie。</p>
     */
    @PostMapping(value = "/api/v1/auth/refresh", produces = "application/json")
    public ApiData<Map<String, Object>> refresh(HttpServletRequest httpRequest, HttpServletResponse response) {
        String ip = clientIpResolver.resolve(httpRequest);
        if (!rateLimiter.tryAcquire("auth:refresh:ip:" + ip, 30, 60)) {
            throw new BusinessException(429, "刷新过于频繁，请稍后再试");
        }
        String presented = readCookie(httpRequest, REFRESH_COOKIE_NAME);
        if (presented == null) {
            clearSessionHint(response);
            throw new BusinessException(FailureReason.REFRESH_REJECTED, "登录状态已失效，请重新登录");
        }
        try {
            // token_version 以数据库当前值为准：改密/封禁后旧会话的刷新立即失效。
            RefreshSessionUseCase.RotatedSession rotated =
                    refreshSessions.rotate(presented);
            String accessToken = jwtUtil.generateToken(rotated.userId(), rotated.tokenVersion(), rotated.next().sessionId());
            writeAccessCookie(response, accessToken);
            writeRefreshCookie(response, rotated.next());
            // refreshed 字段是给客户端的显式契约；拒绝路径以 auth.refresh_rejected 业务码抛出，不进本分支。
            return new ApiData<>(Map.of("refreshed", true));
        } catch (BusinessException rejection) {
            if (FailureReason.REFRESH_REJECTED.equals(rejection.getReason())) {
                clearSessionHint(response);
            }
            throw rejection;
        }
    }

    private void clearSessionHint(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, buildHintCookie(0).toString());
    }

    /**
     * 撤销刷新会话族及当前访问令牌，成功后清除认证、刷新和会话提示 Cookie。
     *
     * <p>撤销依赖不可用时返回 503，保留客户端重试机会。</p>
     */
    @PostMapping("/api/v1/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        String refreshToken = readCookie(request, REFRESH_COOKIE_NAME);
        try {
            if (refreshToken != null) refreshSessions.revokeByRefreshToken(refreshToken);
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedAccount account
                    && account.getSessionId() != null) {
                refreshSessions.revokeByAccessSession(account.getId(), account.getSessionId());
            }
            String token = readCookie(request, AUTH_COOKIE_NAME);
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
    }

    /** 列出当前用户所有活跃的交互式登录会话（不含个人访问令牌）。 */
    @GetMapping(value = "/api/v1/auth/sessions", produces = "application/json")
    public ApiData<List<ActiveSessionResponse>> listSessions() {
        AuthenticatedAccount user = requireAuthenticatedAccount();
        List<ActiveSessionResponse> items = refreshSessions
                .listActiveSessions(user.getId(), user.getSessionId())
                .stream()
                .map(ActiveSessionResponse::from)
                .toList();
        return new ApiData<>(items);
    }

    /** 撤销当前用户指定的单个活跃会话族。 */
    @DeleteMapping("/api/v1/auth/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeSession(@PathVariable long sessionId) {
        AuthenticatedAccount user = requireAuthenticatedAccount();
        refreshSessions.revokeUserSession(user.getId(), sessionId);
    }

    /** 撤销当前用户除本设备当前会话族以外的所有活跃登录会话（保留个人访问令牌）。 */
    @DeleteMapping("/api/v1/auth/sessions/others")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeOtherSessions() {
        AuthenticatedAccount user = requireAuthenticatedAccount();
        if (user.getSessionId() == null) {
            throw new BusinessException(401, "未登录");
        }
        refreshSessions.revokeOtherSessions(user.getId(), user.getSessionId());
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
    @PostMapping(value = "/api/v1/auth/socket/ticket", produces = "application/json")
    public ApiData<Map<String, String>> issueWebSocketTicket() {
        AuthenticatedAccount user = requireAuthenticatedAccount();
        String ticket = jwtUtil.generateShortLivedTicket(
                user.getId(), user.getTokenVersion() == null ? 0L : user.getTokenVersion(), user.getSessionId()
        );
        return new ApiData<>(Map.of("ticket", ticket));
    }

    private AuthenticatedAccount requireAuthenticatedAccount() {
        Object principal = SecurityContextHolder.getContext().getAuthentication() != null
                ? SecurityContextHolder.getContext().getAuthentication().getPrincipal()
                : null;
        return AuthenticatedPrincipals.requireAccount(
                principal instanceof AuthenticatedAccount account ? account : null, "未登录");
    }

    @GetMapping("/api/v1/auth/qq/start")
    @ResponseStatus(HttpStatus.FOUND)
    public ResponseEntity<Void> qqStart(@RequestParam(required = false) String returnTo, HttpServletResponse response) {
        String authorizationUrl = qqOAuthService.authorizationUrl(returnTo);
        String state = org.springframework.web.util.UriComponentsBuilder.fromUriString(authorizationUrl)
                .build().getQueryParams().getFirst("state");
        if (state == null || state.isBlank()) throw new IllegalStateException("OAuth state is missing");
        response.addHeader(HttpHeaders.SET_COOKIE, qqStateCookie(state, 300, "/oauth/qq/callback").toString());
        return ResponseEntity.status(302).location(URI.create(authorizationUrl)).build();
    }

    @GetMapping("/oauth/qq/callback")
    @ResponseStatus(HttpStatus.FOUND)
    public ResponseEntity<Void> qqCallback(@RequestParam String code, @RequestParam String state,
                                         HttpServletRequest request, HttpServletResponse response) {
        String expected = readCookie(request, QQ_STATE_COOKIE_NAME);
        if (state.length() > 128 || expected == null || !java.security.MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), state.getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException(400, "登录请求已失效，请重新发起 QQ 登录");
        }
        QqOAuthUseCase.CallbackResult result = qqOAuthService.callback(code, state);
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Cache-Control", "no-store");
        response.addHeader(HttpHeaders.SET_COOKIE, qqStateCookie("", 0, "/oauth/qq/callback").toString());
        if (result.loginTicket() != null) {
            response.addHeader(HttpHeaders.SET_COOKIE, qqStateCookie(state, 300, "/api/v1/auth/qq").toString());
            String target = "/auth/qq/complete?ticket=" + URLEncoder.encode(result.loginTicket(), StandardCharsets.UTF_8)
                    + "&returnTo=" + URLEncoder.encode(result.returnTo(), StandardCharsets.UTF_8);
            return ResponseEntity.status(302).location(URI.create(target)).build();
        }
        // Binding requires the same browser proof throughout the ten-minute handoff.
        response.addHeader(HttpHeaders.SET_COOKIE, qqStateCookie(state, 600, "/api/v1/auth/qq").toString());
        String target = "/auth/qq/bind?ticket=" + URLEncoder.encode(result.ticket(), StandardCharsets.UTF_8)
                + "&returnTo=" + URLEncoder.encode(result.returnTo(), StandardCharsets.UTF_8);
        return ResponseEntity.status(302).location(URI.create(target)).build();
    }

    @PostMapping(value = "/api/v1/auth/qq/complete", produces = "application/json")
    public ApiData<LoginResponse> qqComplete(@Valid @RequestBody QqCompleteRequest command,
                                            HttpServletRequest request, HttpServletResponse response) {
        LoginResult login = qqOAuthService.completeLogin(command.ticket(), readCookie(request, QQ_STATE_COOKIE_NAME));
        response.addHeader(HttpHeaders.SET_COOKIE, qqStateCookie("", 0, "/api/v1/auth/qq").toString());
        writeSessionCookies(response, login);
        return new ApiData<>(LoginResponse.from(login.response()));
    }

    record QqCompleteRequest(@NotBlank
                             @Pattern(regexp = "[a-f0-9]{64}") String ticket) { }

    @PostMapping(value = "/api/v1/auth/qq/bind", produces = "application/json")
    public ApiData<LoginResponse> qqBind(@Valid @RequestBody QqBindRequest request, HttpServletRequest httpRequest, HttpServletResponse response) {
        String ip = clientIpResolver.resolve(httpRequest);
        if (!rateLimiter.tryAcquire("auth:qq:bind:ip:" + ip, 10, 300)
                || !rateLimiter.tryAcquire("auth:qq:bind:acc:" + request.getAccount().trim().toLowerCase(Locale.ROOT), 5, 300)) {
            throw new BusinessException(429, "操作过于频繁，请稍后再试");
        }
        LoginResult login = qqOAuthService.bind(request.getTicket(), readCookie(httpRequest, QQ_STATE_COOKIE_NAME),
                request.getAccount(), request.getPassword());
        response.addHeader(HttpHeaders.SET_COOKIE, qqStateCookie("", 0, "/api/v1/auth/qq").toString());
        writeSessionCookies(response, login);
        return new ApiData<>(LoginResponse.from(login.response()));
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

    private void writeRefreshCookie(HttpServletResponse response, RefreshSessionUseCase.IssuedSession refresh) {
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

    private ResponseCookie qqStateCookie(String value, long maxAge, String path) {
        return ResponseCookie.from(QQ_STATE_COOKIE_NAME, value).httpOnly(true).secure(cookieSecure)
                .sameSite("Lax").path(path).maxAge(maxAge).build();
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
                // 页面请求也需要 access Cookie，Nuxt SSR 才能转发本次用户凭据。
                // 登出必须使用相同 path 才能删除它；HttpOnly、Secure 与 CSRF 分别保护不同边界。
                .path("/")
                .maxAge(maxAgeSeconds)
                .build();
    }

    /**
     * 刷新令牌 cookie。与 access cookie 的差异：
     * - path 限定 /api/v1/auth——只有认证端点会携带，缩小刷新令牌的传输面；
     *   access cookie 必须保持 path=/（SSR 页面请求需要登录态，见上），两者不能混用。
     * - maxAge 与服务端 auth_session.expires_at 对齐，过期后浏览器自行删除。
     */
    private ResponseCookie buildRefreshCookie(String value, long maxAgeSeconds) {
        return ResponseCookie.from(REFRESH_COOKIE_NAME, value)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(maxAgeSeconds)
                .build();
    }
}
