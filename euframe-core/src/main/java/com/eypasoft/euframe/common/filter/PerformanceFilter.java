package com.eypasoft.euframe.common.filter;

import com.eypasoft.euframe.common.config.HibernateSqlInspector;
import jakarta.servlet.*;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class PerformanceFilter implements Filter {

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        request.setAttribute("x-perf-start-time", System.currentTimeMillis());

        HibernateSqlInspector.reset();

        try {
            chain.doFilter(request, response);
        } finally {
            HibernateSqlInspector.reset();
        }
    }
}
