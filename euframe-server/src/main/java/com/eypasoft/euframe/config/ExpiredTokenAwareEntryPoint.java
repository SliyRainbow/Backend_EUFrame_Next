package com.eypasoft.euframe.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 未认证请求访问受保护 URL 时的统一入口（B6）。
 *
 * <p>两条分支：</p>
 * <ul>
 *   <li>请求带「签名有效但过期」的 access 令牌（过滤器已设置
 *       {@link JwtAuthenticationFilter#EXPIRED_TOKEN_ATTRIBUTE}）→ HTTP 401 +
 *       业务码 40101。客户端收到 40101 走单飞刷新并重放原请求，会话静默恢复。</li>
 *   <li>其余未认证请求（无令牌/签名无效）→ sendError(403)，与历史默认行为
 *       完全一致——不改变既有前端与 E2E 对 403 的依赖。</li>
 * </ul>
 */
public class ExpiredTokenAwareEntryPoint implements AuthenticationEntryPoint {

    static final int ACCESS_EXPIRED_CODE = 40101;

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        if (Boolean.TRUE.equals(request.getAttribute(JwtAuthenticationFilter.EXPIRED_TOKEN_ATTRIBUTE))) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setHeader("Cache-Control", "no-store");
            response.getWriter().write(
                    "{\"code\":" + ACCESS_EXPIRED_CODE + ",\"message\":\"登录状态已过期\",\"data\":null}");
            return;
        }
        // 与 Spring Security 默认 Http403ForbiddenEntryPoint 相同语义：
        // sendError 走 /error，响应体由容器错误页机制决定。
        response.sendError(HttpServletResponse.SC_FORBIDDEN);
    }
}
