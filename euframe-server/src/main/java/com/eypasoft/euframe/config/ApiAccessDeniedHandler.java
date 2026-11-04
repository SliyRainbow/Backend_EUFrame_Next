package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.ApiErrorResponses;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;

import java.io.IOException;

/**
 * 登录了、但这个账号没有权限：HTTP 403，标准 Result 信封。
 *
 * <p>只有已登录的请求会到这里；没登录的由 ExceptionTranslationFilter 交给 {@link ApiAuthenticationEntryPoint} 回 401。
 * 框架的原始消息（"Access is denied"）是英文实现细节，不下发。</p>
 */
public class ApiAccessDeniedHandler implements AccessDeniedHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiAccessDeniedHandler.class);

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        log.warn("访问被拒绝 method={} uri={}", request.getMethod(), request.getRequestURI());
        ApiErrorResponses.write(response, HttpStatus.FORBIDDEN, HttpStatus.FORBIDDEN.value(), "无权执行当前操作");
    }
}
