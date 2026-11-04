package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.model.OffsetPaginationPolicy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Common HTTP safety bound also covers legacy Spring Data endpoints during port migration. */
@Configuration(proxyBeanMethods = false)
public class InteractivePaginationGuard implements WebMvcConfigurer {
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new Guard()).addPathPatterns("/api/**");
    }

    static class Guard implements HandlerInterceptor {
        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            String requested = request.getParameter("page");
            if (requested == null) return true;
            try {
                long page = Long.parseLong(requested);
                long size = request.getParameter("size") == null ? 20 : Long.parseLong(request.getParameter("size"));
                // Use the largest allowed size for the route; both 0-based and 1-based
                // legacy pages are covered conservatively without silently clamping.
                long bound = request.getRequestURI().startsWith("/api/admin/") ? 100 : 50;
                long offset = Math.multiplyExact(Math.max(0, page), size < 1 ? 20 : Math.min(size, bound));
                OffsetPaginationPolicy.requireBounded(offset);
            } catch (NumberFormatException | ArithmeticException invalid) {
                throw new com.eypasoft.euframe.common.exception.BusinessException(400, "分页参数无效");
            }
            return true;
        }
    }
}
