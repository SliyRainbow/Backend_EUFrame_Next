package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.ApiErrorResponses;
import com.eypasoft.euframe.common.security.WebSocketOrigins;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Enumeration;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Browser API writes, including login, must carry a non-simple header.
 *
 * A cross-site HTML form cannot add this header, and cross-origin scripts must
 * pass the configured CORS allow-list before the browser sends the request.
 * Bearer-token clients are exempt because browsers do not attach that
 * credential automatically. The exact payment notification endpoint instead
 * authenticates the gateway's signed payload and never uses the browser session.
 */
@Component
public class CookieCsrfFilter extends OncePerRequestFilter {

    public static final String HEADER_NAME = "X-EUFrame-CSRF";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private static final Pattern SOCKJS_XHR = Pattern.compile("/api/ws/[A-Za-z0-9_-]+/[A-Za-z0-9_-]+/(?:xhr|xhr_streaming|xhr_send)");
    private final WebSocketOrigins socketOrigins;

    public CookieCsrfFilter(WebSocketOrigins socketOrigins) {
        this.socketOrigins = socketOrigins;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (SAFE_METHODS.contains(request.getMethod())) return true;
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (!path.startsWith("/api/")) return true;
        if ("POST".equals(request.getMethod())
                && ("/api/commerce/payments/epay/notify".equals(path)
                || "/api/oauth/token".equals(path) || "/api/oauth/revoke".equals(path))) return true;

        // Browser SockJS XHR cannot set custom headers. Its POSTs use an explicit
        // origin check; STOMP still authenticates and authorizes the frames.
        if ("POST".equals(request.getMethod()) && SOCKJS_XHR.matcher(path).matches()) {
            Enumeration<String> origins = request.getHeaders("Origin");
            if (origins.hasMoreElements() && socketOrigins.permitsTransportPost(origins.nextElement())
                    && !origins.hasMoreElements()) return true;
        }

        if (hasAuthenticationCookie(request)) return false;
        if ("POST".equals(request.getMethod()) && ("/api/v1/auth/native/sessions".equals(path)
                || "/api/v1/auth/native/sessions/refresh".equals(path) || "/api/v1/auth/native/sessions/revoke".equals(path))) return true;

        String authorization = request.getHeader("Authorization");
        return JwtAuthenticationFilter.isBearer(authorization);
    }

    static boolean hasAuthenticationCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return false;
        for (Cookie cookie : cookies) {
            if (JwtAuthenticationFilter.AUTH_COOKIE_NAME.equals(cookie.getName())
                    || "euframe_refresh".equals(cookie.getName())) return true;
        }
        return false;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if ("1".equals(request.getHeader(HEADER_NAME))) {
            filterChain.doFilter(request, response);
            return;
        }

        ApiErrorResponses.write(request, response, HttpStatus.FORBIDDEN, "请求缺少防跨站校验头，已拒绝");
    }
}
