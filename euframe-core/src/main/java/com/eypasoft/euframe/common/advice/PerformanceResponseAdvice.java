package com.eypasoft.euframe.common.advice;

import com.eypasoft.euframe.common.config.HibernateSqlInspector;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

@ControllerAdvice
public class PerformanceResponseAdvice implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(MethodParameter returnType, Class converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
                                  Class selectedConverterType, ServerHttpRequest request, ServerHttpResponse response) {

        Long sqlCount = HibernateSqlInspector.getSqlCount();

        long duration = 0;
        if (request instanceof ServletServerHttpRequest) {
            HttpServletRequest servletRequest = ((ServletServerHttpRequest) request).getServletRequest();
            Object startTimeObj = servletRequest.getAttribute("x-perf-start-time");
            if (startTimeObj != null) {
                long startTime = (long) startTimeObj;
                duration = System.currentTimeMillis() - startTime;
            }
        }

        long freeMem = Runtime.getRuntime().freeMemory() / 1024 / 1024;
        response.getHeaders().add("X-Perf-SQL", String.valueOf(sqlCount));
        response.getHeaders().add("X-Perf-Time", String.valueOf(duration));
        response.getHeaders().add("X-Perf-Mem", String.valueOf(freeMem));

        return body;
    }
}
