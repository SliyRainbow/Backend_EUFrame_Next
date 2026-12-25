package com.eypasoft.euframe.config;

import com.eypasoft.euframe.server.exception.ApiErrorResponses;
import com.eypasoft.euframe.common.exception.FailureReason;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;

/**
 * 未认证请求的统一 HTTP 401 响应入口。
 *
 * <p>签名有效但过期的令牌（{@link JwtAuthenticationFilter#EXPIRED_TOKEN_ATTRIBUTE}）或会话提示 Cookie
 * 触发业务码 auth.access_expired，供客户端尝试刷新。提示 Cookie 不授予身份；其他未认证情况返回问题码 api.authentication_required。</p>
 *
 * <p>已认证但权限不足的请求由 {@link ApiAccessDeniedHandler} 返回 403。</p>
 */
public class ApiAuthenticationEntryPoint implements AuthenticationEntryPoint {

    /** 与 AuthController.SESSION_HINT_COOKIE_NAME 同名：配置层不依赖用户模块的 Web 适配器。 */
    static final String SESSION_HINT_COOKIE_NAME = "euframe_session_hint";

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        if (request.getRequestURI().startsWith(request.getContextPath() + "/api/v1/") || request.getHeader("Authorization") != null) {
            response.setHeader("WWW-Authenticate", "Bearer realm=\"EUFrame API\"");
        }
        if (Boolean.TRUE.equals(request.getAttribute(JwtAuthenticationFilter.EXPIRED_TOKEN_ATTRIBUTE))
                || hasSessionHint(request)) {
            ApiErrorResponses.write(request, response, FailureReason.ACCESS_EXPIRED, "登录状态已过期");
            return;
        }
        ApiErrorResponses.write(request, response, HttpStatus.UNAUTHORIZED, "请先登录");
    }

    static boolean hasSessionHint(HttpServletRequest request) {
        if (request.getCookies() == null) return false;
        for (var cookie : request.getCookies()) {
            if (SESSION_HINT_COOKIE_NAME.equals(cookie.getName()) && "1".equals(cookie.getValue())) return true;
        }
        return false;
    }
}
