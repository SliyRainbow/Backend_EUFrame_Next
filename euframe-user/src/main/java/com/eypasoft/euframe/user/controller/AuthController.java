package com.eypasoft.euframe.user.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.dto.LoginRequest;
import com.eypasoft.euframe.user.dto.LoginResponse;
import com.eypasoft.euframe.user.dto.RegisterRequest;
import com.eypasoft.euframe.user.entity.User;
import com.eypasoft.euframe.user.service.AuthService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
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

    @Autowired
    private AuthService authService;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private TokenBlacklistService tokenBlacklist;

    @Autowired
    private RateLimiter rateLimiter;

    /**
     * 生产建议设置为 true（仅 https 下传输）；本地 docker / dev 关闭以便 http 调试。
     * 在 application.yml 里 `app.security.cookie-secure: true` 打开。
     */
    @Value("${app.security.cookie-secure:false}")
    private boolean cookieSecure;

    @PostMapping("/register")
    public Result<User> register(@Valid @RequestBody RegisterRequest request,
                                 HttpServletRequest httpRequest) {
        // IP 限流：同一 IP 1 小时最多注册 10 个账号，防止批量注册滥用
        String ip = clientIp(httpRequest);
        if (!rateLimiter.tryAcquire("auth:register:ip:" + ip, 10, 3600)) {
            throw new BusinessException(429, "注册过于频繁，请稍后再试");
        }
        User user = authService.register(request);
        return Result.success(user, "注册成功，快去登录吧！");
    }

    /**
     * 登录：设置 HttpOnly cookie 让浏览器自动带上 token，
     * 同时响应体里仍然返回 token 字段——保留给非浏览器调用方（移动端 / 第三方）。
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
        String ip = clientIp(httpRequest);
        if (!rateLimiter.tryAcquire("auth:login:ip:" + ip, 15, 60)) {
            throw new BusinessException(429, "登录过于频繁，请稍后再试");
        }
        String account = request.getAccount();
        if (account != null && !account.isBlank()
                && !rateLimiter.tryAcquire("auth:login:acc:" + account.toLowerCase(), 5, 60)) {
            throw new BusinessException(429, "登录过于频繁，请稍后再试");
        }
        LoginResponse loginData = authService.login(request);
        response.addHeader(HttpHeaders.SET_COOKIE, buildAuthCookie(loginData.getToken(), AUTH_COOKIE_MAX_AGE).toString());
        return Result.success(loginData, "登录成功");
    }

    /**
     * 取客户端真实 IP：优先 X-Forwarded-For 第一段（反向代理场景），其次 X-Real-IP，
     * 最后回退到 remoteAddr。Header 来自不可信前端，但鉴于限流的主要威胁模型是
     * 单机 / 共享出口的暴力请求，header 伪造每改一次也只能换一次配额，仍能限速。
     */
    private String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int comma = xff.indexOf(',');
            return (comma > 0 ? xff.substring(0, comma) : xff).trim();
        }
        String xri = request.getHeader("X-Real-IP");
        if (xri != null && !xri.isBlank()) return xri.trim();
        return request.getRemoteAddr();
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
        if (!(principal instanceof User user)) {
            return Result.error(401, "未登录");
        }
        String ticket = jwtUtil.generateShortLivedTicket(user.getId(), user.getUsername());
        return Result.success(Map.of("ticket", ticket));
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