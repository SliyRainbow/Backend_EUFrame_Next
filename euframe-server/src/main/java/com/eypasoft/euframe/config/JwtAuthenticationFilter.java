package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.ApiErrorResponses;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.MediaTicketContext;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

@Component
@Slf4j
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    /** Keep aligned with AuthController without coupling the filter to a web adapter. */
    static final String NATIVE_CLIENT_ATTRIBUTE = "euframe.native-client";
    public static final String AUTH_COOKIE_NAME = "euframe_token";

    /**
     * 请求携带「签名有效但已过期」的 access 令牌时由本过滤器设置。
     * 入口点据此对受保护 URL 返回 401 + 业务码 auth.access_expired，客户端走静默刷新；
     * 公开 URL 不受影响——过期令牌的请求仍按游客放行。
     */
    public static final String EXPIRED_TOKEN_ATTRIBUTE = "euframe.auth.token-expired";

    private final JwtUtil jwtUtil;
    private final TokenBlacklistService tokenBlacklist;
    private final AccessSessionVerifier sessions;

    public JwtAuthenticationFilter(JwtUtil jwtUtil,
                                   TokenBlacklistService tokenBlacklist,
                                   AccessSessionVerifier sessions) {
        this.jwtUtil = jwtUtil;
        this.tokenBlacklist = tokenBlacklist;
        this.sessions = sessions;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        String bearer = readTokenFromAuthHeader(request);
        if (bearer != null && CookieCsrfFilter.hasAuthenticationCookie(request)) {
            ApiErrorResponses.write(request, response, HttpStatus.BAD_REQUEST, "请只使用一种会话凭据");
            return;
        }
        String credential = bearer != null ? bearer : readTokenFromCookie(request);

        if (credential != null && SecurityContextHolder.getContext().getAuthentication() == null) {
            try {
                authenticate(credential, bearer != null, request);
            } catch (RuntimeException failure) {
                // Credentials could not be checked: do not silently turn this request into a guest request.
                SecurityContextHolder.clearContext();
                log.error("Token authentication unavailable exceptionType={}", failure.getClass().getSimpleName());
                response.setHeader(HttpHeaders.RETRY_AFTER, "5");
                ApiErrorResponses.write(request, response, HttpStatus.SERVICE_UNAVAILABLE, "登录校验暂不可用，请稍后再试");
                return;
            }
        }

        if (Boolean.TRUE.equals(request.getAttribute(NATIVE_CLIENT_ATTRIBUTE))) {
            String path = MaintenanceModeFilter.extractPath(request);
            if (path.startsWith("/api/v1/admin/")
                    || path.equals("/api/v1/auth/logout")
                    || path.equals("/api/v1/auth/refresh")
                    || WebSessionOnlyPaths.matches(path)) {
                ApiErrorResponses.write(request, response, HttpStatus.FORBIDDEN, "外部访问令牌无权操作后台或账号主权入口");
                return;
            }
        }
        // Downstream exceptions must propagate unchanged, and the chain must run at most once.
        filterChain.doFilter(request, response);
    }

    private void authenticate(String credential, boolean fromBearer, HttpServletRequest request) {
        if (fromBearer && credential.startsWith(AccessSessionVerifier.PERSONAL_TOKEN_PREFIX)) {
            AuthenticatedAccount user = sessions.authenticatePersonalToken(credential).orElse(null);
            if (user == null || !user.isNativeClient()) return;
            establishPrincipal(user, true, null, request);
            return;
        }

        JwtUtil.VerifiedToken token;
        try {
            token = jwtUtil.verifyToken(credential);
        } catch (io.jsonwebtoken.ExpiredJwtException expired) {
            Object scope = expired.getClaims().get("scope");
            if (fromBearer ? JwtUtil.NATIVE_SCOPE.equals(scope) : JwtUtil.ACCESS_SCOPE.equals(scope)) {
                request.setAttribute(EXPIRED_TOKEN_ATTRIBUTE, Boolean.TRUE);
            }
            log.debug("JWT expired; request continues anonymous");
            return;
        } catch (JwtException | IllegalArgumentException invalidToken) {
            log.debug("JWT verification rejected exceptionType={}", invalidToken.getClass().getSimpleName());
            return;
        }
        boolean mediaAccess = JwtUtil.MEDIA_SCOPE.equals(token.scope());
        if (mediaAccess && !matchesMediaRequest(token.media(), request)) return;
        boolean nativeAccess = JwtUtil.NATIVE_SCOPE.equals(token.scope()) || mediaAccess;
        if (nativeAccess != fromBearer) return;
        if ((!JwtUtil.ACCESS_SCOPE.equals(token.scope()) && !nativeAccess) || token.userId() == null
                || token.userId() <= 0 || token.tokenVersion() < 0) return;
        if (token.jti() != null && tokenBlacklist.isRevoked(token.jti())) return;
        if (tokenBlacklist.isUserTokenRevoked(token.userId(), token.issuedAtMillis())) return;
        if (token.sessionId() == null) {
            request.setAttribute(EXPIRED_TOKEN_ATTRIBUTE, Boolean.TRUE);
            return;
        }
        if (token.sessionId() <= 0) return;
        var user = sessions.authenticate(token.userId(), token.sessionId(), token.tokenVersion()).orElse(null);
        if (user == null || nativeAccess != user.isNativeClient()) return;

        establishPrincipal(user, nativeAccess, mediaAccess ? token.media() : null, request);
    }

    private static void establishPrincipal(
            AuthenticatedAccount user,
            boolean nativeAccess,
            MediaTicketContext media,
            HttpServletRequest request
    ) {
        if (nativeAccess) request.setAttribute(NATIVE_CLIENT_ATTRIBUTE, Boolean.TRUE);
        if (media != null) request.setAttribute(MediaTicketContext.REQUEST_ATTRIBUTE, media);
        String role = user.getRole() == null ? "USER" : user.getRole();
        var authentication = new UsernamePasswordAuthenticationToken(user, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static boolean matchesMediaRequest(MediaTicketContext media, HttpServletRequest request) {
        if (media == null || !("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod()))) return false;
        if (!("/api/v1/media/" + media.assetId() + "/content").equals(MaintenanceModeFilter.extractPath(request))) return false;
        String disposition = request.getParameter("disposition");
        if (!media.disposition().equals(disposition == null ? "inline" : disposition)) return false;
        String article = request.getParameter("articleId");
        return Objects.equals(article, media.articleId() == null ? null : media.articleId().toString());
    }

    private String readTokenFromCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (AUTH_COOKIE_NAME.equals(cookie.getName())) {
                String value = cookie.getValue();
                if (value != null && !value.isEmpty()) return value;
            }
        }
        return null;
    }

    private String readTokenFromAuthHeader(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (isBearer(header)) {
            return header.substring(7);
        }
        return null;
    }

    static boolean isBearer(String header) {
        return header != null && header.length() > 7 && header.regionMatches(true, 0, "Bearer ", 0, 7);
    }
}
