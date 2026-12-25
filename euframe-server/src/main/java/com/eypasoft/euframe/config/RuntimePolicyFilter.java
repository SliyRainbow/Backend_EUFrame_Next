package com.eypasoft.euframe.config;

import com.eypasoft.euframe.server.exception.ApiErrorResponses;
import com.eypasoft.euframe.common.exception.BusinessException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.lang.NonNull;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** 将过滤器中的访问策略读取故障转换为不可缓存的 503 响应。 */
abstract class RuntimePolicyFilter extends OncePerRequestFilter {
    @Override
    protected final void doFilterInternal(@NonNull HttpServletRequest request,
                                          @NonNull HttpServletResponse response,
                                          @NonNull FilterChain chain) throws ServletException, IOException {
        boolean allowed;
        try {
            allowed = allowRequest(request, response);
        } catch (BusinessException exception) {
            if (exception.getStatus() != 503) throw exception;
            unavailable(request, response);
            return;
        } catch (DataAccessException exception) {
            unavailable(request, response);
            return;
        }
        if (allowed) chain.doFilter(request, response);
    }

    protected abstract boolean allowRequest(HttpServletRequest request, HttpServletResponse response) throws IOException;

    private static void unavailable(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setHeader("Retry-After", "30");
        ApiErrorResponses.write(request, response, HttpStatus.SERVICE_UNAVAILABLE, "站点访问规则暂时不可用，请稍后重试");
    }
}
