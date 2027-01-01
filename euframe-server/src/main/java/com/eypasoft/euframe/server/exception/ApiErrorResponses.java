package com.eypasoft.euframe.server.exception;

import com.eypasoft.euframe.common.exception.FailureReason;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Writes protocol errors before a request reaches MVC. The JSON resource contract matches the controller advice. */
public final class ApiErrorResponses {

    /** 信封只有固定几个字段，用不着应用的 ObjectMapper 配置。 */
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private ApiErrorResponses() {
    }

    public static void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status, String message) throws IOException {
        write(request, response, FailureReason.forStatus(status.value()), message);
    }

    public static void write(HttpServletRequest request, HttpServletResponse response, FailureReason reason, String message) throws IOException {
        response.setStatus(reason.status());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (path.startsWith("/api/oauth/")) {
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            String error = reason.status() >= 500 ? "temporarily_unavailable" : "access_denied";
            response.getWriter().write(JSON.writeValueAsString(java.util.Map.of("error", error)));
            return;
        }
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.addHeader(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE);
        response.getWriter().write(JSON.writeValueAsString(ApiProblem.of(reason, null, message, new Object[0], response.getHeader("X-Request-ID"))));
    }
}
