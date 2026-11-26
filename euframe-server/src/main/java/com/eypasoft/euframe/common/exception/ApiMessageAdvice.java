package com.eypasoft.euframe.common.exception;

import com.eypasoft.euframe.common.response.ApiBusinessCode;
import com.eypasoft.euframe.common.response.Result;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/** Standard messages for clients without a translated domain key; HTTP status/business code stays unchanged. */
@RestControllerAdvice
public class ApiMessageAdvice implements ResponseBodyAdvice<Object> {
    @Override
    public boolean supports(MethodParameter type, Class<? extends HttpMessageConverter<?>> converter) { return true; }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter type, MediaType contentType,
                                  Class<? extends HttpMessageConverter<?>> converter, ServerHttpRequest request,
                                  ServerHttpResponse response) {
        if (!(body instanceof Result<?> result) || result.getCode() == null) return body;
        response.getHeaders().add("Vary", "Accept-Language");
        localize(result);
        return body;
    }

    /**
     * Fills the default key for a response without one. Filter-level errors (see {@link ApiErrorResponses})
     * use the same rule, so a client cannot tell which layer rejected the request.
     */
    static <T> Result<T> localize(Result<T> result) {
        if (result.getCode() == null || result.getMessageKey() != null) return result;
        String key = defaultKey(result.getCode());
        result.setMessageKey(key);
        // Keep existing detailed Chinese messages during incremental domain migration.
        // Other locales receive a translated safe fallback rather than mixed-language text.
        if (!LocaleContextHolder.getLocale().getLanguage().equals("zh")) {
            result.setMessage(ApiMessages.resolve(key, new Object[0], result.getMessage()));
        }
        return result;
    }

    private static String defaultKey(int code) {
        return switch (code) {
            case 200 -> "api.success";
            case 401, ApiBusinessCode.ACCESS_EXPIRED, ApiBusinessCode.REFRESH_REJECTED -> "api.authentication_required";
            case 403, ApiBusinessCode.RATING_RESTRICTED -> "api.forbidden";
            case ApiBusinessCode.MODULE_DISABLED -> "system.module_disabled";
            case ApiBusinessCode.MAINTENANCE_MODE -> "system.maintenance_mode";
            case ApiBusinessCode.COMMENTS_CLOSED -> "interaction.comments_closed";
            case 404 -> "api.not_found";
            case 409 -> "api.conflict";
            case 410 -> "api.expired";
            case 413 -> "api.too_large";
            case 429 -> "api.rate_limited";
            default -> code >= 500 && code < 600 ? "api.unavailable" : "api.invalid_request";
        };
    }
}
