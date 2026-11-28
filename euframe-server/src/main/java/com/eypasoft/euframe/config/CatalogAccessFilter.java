package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.ApiErrorResponses;
import com.eypasoft.euframe.user.api.ApplicationTokenAccess;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/** A catalog application is not a user. The guest browsing and maintenance policies still apply. */
final class CatalogAccessFilter extends OncePerRequestFilter {
    static final String CLIENT_ATTRIBUTE = CatalogAccessFilter.class.getName() + ".client";
    private static final Pattern ARTICLE_PATH = Pattern.compile("/api/v1/articles/[1-9][0-9]{0,18}");
    private final ApplicationTokenAccess applications;

    CatalogAccessFilter(ApplicationTokenAccess applications) {
        this.applications = applications;
    }

    static boolean isResource(HttpServletRequest request) {
        String path = MaintenanceModeFilter.extractPath(request);
        return "GET".equals(request.getMethod()) && ("/api/v1/taxonomy".equals(path)
                || "/api/v1/articles".equals(path) || ARTICLE_PATH.matcher(path).matches());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws IOException, ServletException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (JwtAuthenticationFilter.isBearer(header)
                && header.startsWith(ApplicationTokenAccess.ACCESS_PREFIX, 7)) {
            if (hasUserCookie(request) || !isResource(request)) {
                response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"insufficient_scope\"");
                ApiErrorResponses.write(request, response, HttpStatus.FORBIDDEN, "应用凭据仅能读取开放目录");
                return;
            }
            try {
                UUID clientId = applications.identify(header.substring(7)).orElse(null);
                if (clientId == null) {
                    response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\"");
                    ApiErrorResponses.write(request, response, HttpStatus.UNAUTHORIZED, "应用令牌无效或已过期");
                    return;
                }
                if (!applications.withinReadQuota(clientId)) {
                    response.setHeader(HttpHeaders.RETRY_AFTER, "60");
                    ApiErrorResponses.write(request, response, HttpStatus.TOO_MANY_REQUESTS, "应用请求频率超过限额");
                    return;
                }
                request.setAttribute(CLIENT_ATTRIBUTE, clientId);
            } catch (DataAccessException unavailable) {
                response.setHeader(HttpHeaders.RETRY_AFTER, "5");
                ApiErrorResponses.write(request, response, HttpStatus.SERVICE_UNAVAILABLE, "应用凭据校验暂不可用");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private static boolean hasUserCookie(HttpServletRequest request) {
        if (request.getCookies() == null) return false;
        for (var cookie : request.getCookies()) {
            if ("euframe_token".equals(cookie.getName()) || "euframe_refresh".equals(cookie.getName())) return true;
        }
        return false;
    }
}
