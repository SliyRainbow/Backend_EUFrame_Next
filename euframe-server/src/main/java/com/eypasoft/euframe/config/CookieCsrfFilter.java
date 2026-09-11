package com.eypasoft.euframe.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * Cookie-authenticated API writes must carry a non-simple header.
 *
 * A cross-site HTML form cannot add this header, and cross-origin scripts must
 * pass the configured CORS allow-list before the browser sends the request.
 * Bearer-token clients are exempt because browsers do not attach that
 * credential automatically.
 */
@Component
public class CookieCsrfFilter extends OncePerRequestFilter {

    public static final String HEADER_NAME = "X-EUFrame-CSRF";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (SAFE_METHODS.contains(request.getMethod())) return true;
        if (!request.getRequestURI().startsWith("/api/")) return true;

        if (hasAuthenticationCookie(request)) return false;

        String authorization = request.getHeader("Authorization");
        return authorization != null && authorization.startsWith("Bearer ");
    }

    private static boolean hasAuthenticationCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return false;
        for (Cookie cookie : cookies) {
            if (JwtAuthenticationFilter.AUTH_COOKIE_NAME.equals(cookie.getName())) return true;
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

        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"code\":403,\"message\":\"CSRF request rejected\",\"data\":null}");
    }
}