package com.eypasoft.euframe.common.exception;

import com.eypasoft.euframe.common.response.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 过滤器直接写出的错误响应：没登录、登录了但没权限、防跨站校验不过、登录校验暂不可用。
 *
 * <p>这些请求还没进控制器，{@link GlobalExceptionHandler} 和 {@link ApiMessageAdvice} 管不到。
 * 这里写出同一个 {@link Result} 信封，按同一条规则补 messageKey 与译文，
 * 客户端只看 HTTP 状态码和业务码，不必分辨请求是在哪一层被拒的。</p>
 */
public final class ApiErrorResponses {

    /** 信封只有固定几个字段，用不着应用的 ObjectMapper 配置。 */
    private static final ObjectMapper JSON = new ObjectMapper();

    private ApiErrorResponses() {
    }

    /**
     * @param code    业务码：普通失败就是 HTTP 状态码，要客户端改变行为的见 ApiBusinessCode
     * @param message 中文文案；其他语言按业务码换成安全译文
     */
    public static void write(HttpServletResponse response, HttpStatus status, int code, String message)
            throws IOException {
        Result<Void> body = ApiMessageAdvice.localize(Result.error(code, message));
        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.addHeader(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE);
        response.getWriter().write(JSON.writeValueAsString(body));
    }
}
