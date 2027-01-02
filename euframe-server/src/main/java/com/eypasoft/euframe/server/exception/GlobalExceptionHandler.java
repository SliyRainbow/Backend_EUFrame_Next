package com.eypasoft.euframe.server.exception;

import com.eypasoft.euframe.common.exception.FailureReason;

import com.eypasoft.euframe.common.exception.BusinessException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.slf4j.MDC;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.validation.FieldError;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.security.access.AccessDeniedException;

import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiProblem> handleBusinessException(BusinessException e) {
        log.warn("业务异常: {}", e.getMessage());
        return problem(e.getReason(), e.getMessageKey(), e.getMessage(), e.getMessageArguments(), new HttpHeaders());
    }

    /**
     * @RequestBody 上的 @Valid 校验失败：把所有字段错误聚合成一行 message，便于前端展示。
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiProblem> handleValidation(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(this::formatFieldError)
                .collect(Collectors.joining("; "));
        log.warn("参数校验失败: {}", msg);
        return msg.isEmpty() ? problem(400, "api.validation_failed", "参数校验失败") : problem(400, msg);
    }

    /**
     * Controller 类标注 @Validated 时，@RequestParam / @PathVariable 上的约束失败走这里。
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiProblem> handleConstraintViolation(ConstraintViolationException e) {
        String msg = e.getConstraintViolations().stream()
                .map(this::formatViolation)
                .collect(Collectors.joining("; "));
        log.warn("参数约束失败: {}", msg);
        return msg.isEmpty() ? problem(400, "api.validation_failed", "参数校验失败") : problem(400, msg);
    }

    /**
     * 请求体格式错误（JSON 解析失败、空 body 等）。返回 400 而非 500，避免暴露堆栈。
     *
     * <p>请求体直接读成领域值对象时（如主题设置），值对象在构造时自己校验，不合规抛的是业务异常、
     * 被 JSON 解析包了一层——按业务异常回给前端，用户能看到具体哪里不对，而不是一句「格式错误」。</p>
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiProblem> handleNotReadable(HttpMessageNotReadableException e) {
        for (Throwable cause = e.getCause(); cause != null && cause != cause.getCause(); cause = cause.getCause()) {
            if (cause instanceof BusinessException business) return handleBusinessException(business);
        }
        log.warn("请求体解析失败 exceptionType={}", e.getMostSpecificCause().getClass().getSimpleName());
        return problem(400, "api.request_body_invalid", "请求体格式错误");
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiProblem> handleMissingParam(MissingServletRequestParameterException e) {
        return problem(400, "api.missing_parameter", "缺少必要参数：" + e.getParameterName(), e.getParameterName());
    }

    /** 必填请求头缺失（如购买必须带的 Idempotency-Key）：是调用方的错，不是 500。 */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiProblem> handleMissingHeader(MissingRequestHeaderException e) {
        return problem(400, "api.missing_header", "缺少必要请求头：" + e.getHeaderName(), e.getHeaderName());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiProblem> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return problem(400, "api.parameter_type_mismatch", "参数类型错误：" + e.getName(), e.getName());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiProblem> handleNoResourceFound(NoResourceFoundException e) {
        return problem(404, "api.endpoint_not_found", "接口不存在");
    }

    /**
     * 将未分类的参数异常转换为固定响应，避免向客户端披露内部类名和路径。
     * 业务校验通过 BusinessException 提供面向用户的错误信息。
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiProblem> handleIllegalArgument(IllegalArgumentException e) {
        log.warn("请求参数无效 exceptionType={}", e.getClass().getSimpleName());
        return problem(400, "api.invalid_argument", "请求参数无效");
    }

    /**
     * 方法上的 {@code @PreAuthorize} 拒绝、业务代码抛的 AccessDeniedException：原样交回 Spring Security。
     *
     * <p>该回 401 还是 403 看这个请求有没有登录——没登录要先登录（令牌过期还得回 auth.access_expired 让客户端刷新），
     * 登录了才是无权操作。这个判断由 ExceptionTranslationFilter 来做，和 URL 规则的拒绝走同一条路
     * （config 包的 ApiAuthenticationEntryPoint / ApiAccessDeniedHandler 写响应）。
     * 在这里就地回 403，没登录的人就会看到「无权操作」。下面兜底的 Exception 处理会把它当成 500，所以这里要接住再抛。</p>
     */
    @ExceptionHandler(AccessDeniedException.class)
    public void handleAccessDenied(AccessDeniedException e) {
        throw e;
    }

    @ExceptionHandler({ExpiredJwtException.class, JwtException.class})
    public ResponseEntity<ApiProblem> handleJwtException(Exception e) {
        // 不需要打印堆栈，只打印消息即可，因为过期是正常现象
        log.warn("JWT 认证失败/过期 exceptionType={}", e.getClass().getSimpleName());
        return problem(401, "api.session_expired", "登录已过期，请重新登录");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiProblem> handleDataIntegrityViolation(DataIntegrityViolationException e) {
        log.warn("数据库约束冲突: {}", e.getMostSpecificCause().getClass().getSimpleName());
        return problem(409, "api.data_conflict", "数据已存在或当前操作与现有数据冲突");
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ApiProblem> handleOptimisticLock(ObjectOptimisticLockingFailureException e) {
        log.warn("并发更新冲突: {}", e.getPersistentClassName());
        return problem(409, "api.optimistic_lock_conflict", "数据已被其他请求修改，请刷新后重试");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiProblem> handleMaxUploadSize(MaxUploadSizeExceededException e) {
        log.warn("上传文件超过服务端限制");
        return problem(413, "api.upload_too_large", "上传文件过大");
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiProblem> handleMethodValidation(HandlerMethodValidationException e) {
        log.warn("方法参数校验失败: {}", e.getMessage());
        return problem(400, "api.method_validation_failed", "请求参数校验失败");
    }

    /**
     * 保留 ResponseStatusException 的 HTTP 状态和公开原因，以统一问题详情返回。
     */
    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public ResponseEntity<ApiProblem> handleResponseStatus(org.springframework.web.server.ResponseStatusException e) {
        HttpStatus status = HttpStatus.resolve(e.getStatusCode().value());
        String reason = e.getReason();
        log.warn("ResponseStatusException status={} reason={}", e.getStatusCode().value(), reason);
        int statusCode = status == null ? 500 : status.value();
        if (reason == null) {
            return problem(FailureReason.forStatus(statusCode), "api.request_failed", "请求失败", new Object[0], e.getHeaders());
        }
        return problem(FailureReason.forStatus(statusCode), null, reason, new Object[0], e.getHeaders());
    }

    @ExceptionHandler({HttpRequestMethodNotSupportedException.class, HttpMediaTypeNotSupportedException.class,
            HttpMediaTypeNotAcceptableException.class})
    public ResponseEntity<ApiProblem> handleNegotiation(jakarta.servlet.ServletException exception) {
        ErrorResponse error = (ErrorResponse) exception;
        int status = error.getStatusCode().value();
        return problem(FailureReason.forStatus(status), null, HttpStatus.valueOf(status).getReasonPhrase(), new Object[0], error.getHeaders());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiProblem> handleException(Exception e) {
        log.error("系统内部异常", e);
        return problem(500, "api.internal_error", "服务器开小差了，请稍后再试");
    }

    private ResponseEntity<ApiProblem> problem(int status, String detail) {
        return problem(FailureReason.forStatus(status), null, detail, new Object[0], new HttpHeaders());
    }

    private ResponseEntity<ApiProblem> problem(int status, String messageKey, String fallback, Object... arguments) {
        return problem(FailureReason.forStatus(status), messageKey, fallback, arguments, new HttpHeaders());
    }

    private ResponseEntity<ApiProblem> problem(FailureReason reason, String key, String detail, Object[] arguments, HttpHeaders headers) {
        var body = ApiProblem.of(reason, key, detail, arguments, MDC.get("traceId"));
        return ResponseEntity.status(body.status()).headers(headers).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .header(HttpHeaders.CACHE_CONTROL, "no-store").varyBy(HttpHeaders.ACCEPT_LANGUAGE).body(body);
    }

    private String formatFieldError(FieldError err) {
        String defaultMessage = err.getDefaultMessage();
        String message = defaultMessage != null
                ? defaultMessage
                : ApiMessages.resolve("api.field_validation_failed", new Object[0], "校验失败");
        return err.getField() + ": " + message;
    }

    private String formatViolation(ConstraintViolation<?> v) {
        String path = v.getPropertyPath() != null ? v.getPropertyPath().toString() : "param";
        // 取最后一段（方法名.参数名 → 参数名）
        int dot = path.lastIndexOf('.');
        if (dot >= 0 && dot < path.length() - 1) path = path.substring(dot + 1);
        return path + ": " + v.getMessage();
    }
}
