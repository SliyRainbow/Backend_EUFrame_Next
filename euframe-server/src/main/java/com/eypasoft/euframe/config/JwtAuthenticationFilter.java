package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

@Component
@Slf4j
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    /** Keep aligned with AuthController without coupling the filter to a web adapter. */
    public static final String AUTH_COOKIE_NAME = "euframe_token";

    /**
     * 请求携带「签名有效但已过期」的 access 令牌时由本过滤器设置（B6）。
     * 入口点据此对受保护 URL 返回 401 + 业务码 40101，客户端走静默刷新；
     * 公开 URL 不受影响——过期令牌的请求仍按游客放行。
     */
    public static final String EXPIRED_TOKEN_ATTRIBUTE = "euframe.auth.token-expired";

    private final JwtUtil jwtUtil;
    private final IdentityAccountDirectory accounts;
    private final TokenBlacklistService tokenBlacklist;

    public JwtAuthenticationFilter(JwtUtil jwtUtil, IdentityAccountDirectory accounts,
                                   TokenBlacklistService tokenBlacklist) {
        this.jwtUtil = jwtUtil;
        this.accounts = accounts;
        this.tokenBlacklist = tokenBlacklist;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        String jwt = readTokenFromCookie(request);
        if (jwt == null) jwt = readTokenFromAuthHeader(request);

        if (jwt != null && SecurityContextHolder.getContext().getAuthentication() == null) {
            try {
                authenticate(jwt, request);
            } catch (RuntimeException failure) {
                // Credentials could not be checked: do not silently turn this request into a guest request.
                SecurityContextHolder.clearContext();
                log.error("JWT authentication unavailable exceptionType={}", failure.getClass().getSimpleName());
                response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.setHeader("Cache-Control", "no-store");
                response.setHeader("Retry-After", "5");
                response.getWriter().write("{\"code\":503,\"message\":\"Authentication service unavailable\",\"data\":null}");
                return;
            }
        }

        // Downstream exceptions must propagate unchanged, and the chain must run at most once.
        filterChain.doFilter(request, response);
    }

    private void authenticate(String jwt, HttpServletRequest request) {
        JwtUtil.VerifiedToken token;
        try {
            token = jwtUtil.verifyToken(jwt);
        } catch (io.jsonwebtoken.ExpiredJwtException expired) {
            // jjwt 先验签后检查 exp——ExpiredJwtException 意味着签名有效、只是过期。
            // 请求保持游客（公开 URL 可继续浏览），但给入口点留下信号：
            // 受保护 URL 会以 40101 拒绝，客户端据此单飞刷新（B6）。
            request.setAttribute(EXPIRED_TOKEN_ATTRIBUTE, Boolean.TRUE);
            log.debug("JWT expired; request continues anonymous");
            return;
        } catch (JwtException | IllegalArgumentException invalidToken) {
            // JWT parser messages can contain attacker-controlled claims; only log the exception type.
            log.debug("JWT verification rejected exceptionType={}", invalidToken.getClass().getSimpleName());
            return;
        }
        if (!JwtUtil.ACCESS_SCOPE.equals(token.scope()) || token.userId() == null
                || token.userId() <= 0 || token.tokenVersion() < 0) return;
        if (token.jti() != null && tokenBlacklist.isRevoked(token.jti())) return;
        if (tokenBlacklist.isUserTokenRevoked(token.userId(), token.issuedAtMillis())) return;

        IdentityAccountView user = accounts.findById(token.userId()).orElse(null);
        if (user == null || !Objects.equals(user.id(), token.userId()) || !user.active()
                || user.currentTokenVersion() != token.tokenVersion()) return;

        String role = user.role() == null ? "USER" : user.role();
        var authentication = new UsernamePasswordAuthenticationToken(user, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private String readTokenFromCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (AUTH_COOKIE_NAME.equals(cookie.getName())) {
                String value = cookie.getValue();
                return value == null || value.isEmpty() ? null : value;
            }
        }
        return null;
    }

    private String readTokenFromAuthHeader(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        return header == null || !header.startsWith("Bearer ") ? null : header.substring(7);
    }
}
