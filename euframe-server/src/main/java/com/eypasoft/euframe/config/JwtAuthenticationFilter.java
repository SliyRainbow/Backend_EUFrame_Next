package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;

import lombok.extern.slf4j.Slf4j;

@Component
@Slf4j
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    /**
     * Cookie 名要跟 AuthController.AUTH_COOKIE_NAME 保持一致；改名时两处都要改。
     * 单独定义而不是常量引用是为了让本 filter 不依赖 user 模块（尽量保持 server 层稳定）。
     */
    public static final String AUTH_COOKIE_NAME = "euframe_token";

    private final JwtUtil jwtUtil;
    private final IdentityAccountDirectory accounts;
    private final TokenBlacklistService tokenBlacklist;

    public JwtAuthenticationFilter(
            JwtUtil jwtUtil,
            IdentityAccountDirectory accounts,
            TokenBlacklistService tokenBlacklist
    ) {
        this.jwtUtil = jwtUtil;
        this.accounts = accounts;
        this.tokenBlacklist = tokenBlacklist;
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {

        // 优先从 HttpOnly cookie 读 token，找不到再回退到 Authorization 头。
        // 回退是为了：1) WebSocket / 第三方调用方继续用 Bearer 头；
        //          2) 前端切换为 cookie 期间的兼容窗口。
        String jwt = readTokenFromCookie(request);
        if (jwt == null) {
            jwt = readTokenFromAuthHeader(request);
        }

        if (jwt == null) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            // HTTP API 只接受 access token。WS ticket 即使被前端误放进 Authorization
            // 也不能升级成完整 REST 会话。
            if (!JwtUtil.ACCESS_SCOPE.equals(jwtUtil.extractScope(jwt))) {
                filterChain.doFilter(request, response);
                return;
            }

            // 黑名单校验：logout 后的 token 即使未过期也要拒绝（避免已 logout 的 cookie
            // 被偷出后 7 天内仍可冒用）。
            String jti = jwtUtil.extractJti(jwt);
            if (jti != null && tokenBlacklist.isRevoked(jti)) {
                filterChain.doFilter(request, response);
                return;
            }

            // user-level cutoff：改密 / 强制踢下线时写入。
            // 任何 iat 早于 cutoff 的 token 一律拒绝——不需要枚举全部 jti，
            // 一次写入即可吊销该用户跨多端的全部历史 token。
            Long claimUserId = jwtUtil.extractUserId(jwt);
            long iat = jwtUtil.extractIssuedAtMillis(jwt);
            if (claimUserId != null && tokenBlacklist.isUserTokenRevoked(claimUserId, iat)) {
                filterChain.doFilter(request, response);
                return;
            }

            if (claimUserId != null && SecurityContextHolder.getContext().getAuthentication() == null) {
                IdentityAccountView user = accounts.findById(claimUserId).orElse(null);
                long claimTokenVersion = jwtUtil.extractTokenVersion(jwt);

                if (user != null
                        && java.util.Objects.equals(user.id(), claimUserId)
                        && user.active()
                        && user.currentTokenVersion() == claimTokenVersion) {
                    String role = user.role();
                    if (role == null) role = "USER";

                    SimpleGrantedAuthority authority = new SimpleGrantedAuthority("ROLE_" + role);
                    UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                            user,
                            null,
                            Collections.singletonList(authority)
                    );
                    authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                    SecurityContextHolder.getContext().setAuthentication(authToken);
                }
            }
        } catch (Exception e) {
            log.debug("JWT verification rejected: {}", e.getMessage());
        }

        filterChain.doFilter(request, response);
    }

    private String readTokenFromCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie c : cookies) {
            if (AUTH_COOKIE_NAME.equals(c.getName())) {
                String v = c.getValue();
                return (v != null && !v.isEmpty()) ? v : null;
            }
        }
        return null;
    }

    private String readTokenFromAuthHeader(HttpServletRequest request) {
        String h = request.getHeader("Authorization");
        if (h == null || !h.startsWith("Bearer ")) return null;
        return h.substring(7);
    }

}
