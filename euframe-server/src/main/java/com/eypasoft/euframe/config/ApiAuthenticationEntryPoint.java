package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.ApiErrorResponses;
import com.eypasoft.euframe.common.response.ApiBusinessCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;

/**
 * 没登录的请求碰上要登录的接口：HTTP 401，响应体是标准 Result 信封。
 *
 * <ul>
 *   <li>带着签名有效但已过期的访问令牌（过滤器设了 {@link JwtAuthenticationFilter#EXPIRED_TOKEN_ATTRIBUTE}），
 *       或者浏览器还留着会话提示 cookie（访问令牌的 cookie 先到期、被浏览器丢了）→ 业务码 40101，
 *       客户端单飞刷新后重放原请求（B6）。提示 cookie 只决定要不要试着恢复，不给任何身份。</li>
 *   <li>其余（没带令牌、令牌无效或已撤销）→ 业务码 401「请先登录」。</li>
 * </ul>
 *
 * <p>登录了但权限不够是另一回事，回 403，见 {@link ApiAccessDeniedHandler}。该走哪一边由 Spring Security 的
 * ExceptionTranslationFilter 按「这个请求有没有登录」决定；方法上的 {@code @PreAuthorize} 拒绝也交回给它
 * （见 GlobalExceptionHandler#handleAccessDenied），和 URL 规则的拒绝结果一致。</p>
 */
public class ApiAuthenticationEntryPoint implements AuthenticationEntryPoint {

    /** 与 AuthController.SESSION_HINT_COOKIE_NAME 同名：配置层不依赖用户模块的 Web 适配器。 */
    static final String SESSION_HINT_COOKIE_NAME = "euframe_session_hint";

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        if (Boolean.TRUE.equals(request.getAttribute(JwtAuthenticationFilter.EXPIRED_TOKEN_ATTRIBUTE))
                || hasSessionHint(request)) {
            ApiErrorResponses.write(response, HttpStatus.UNAUTHORIZED, ApiBusinessCode.ACCESS_EXPIRED, "登录状态已过期");
            return;
        }
        ApiErrorResponses.write(response, HttpStatus.UNAUTHORIZED, HttpStatus.UNAUTHORIZED.value(), "请先登录");
    }

    private static boolean hasSessionHint(HttpServletRequest request) {
        if (request.getCookies() == null) return false;
        for (var cookie : request.getCookies()) {
            if (SESSION_HINT_COOKIE_NAME.equals(cookie.getName()) && "1".equals(cookie.getValue())) return true;
        }
        return false;
    }
}
