package com.eypasoft.euframe.common.exception;

import com.eypasoft.euframe.common.response.ApiBusinessCode;
import com.eypasoft.euframe.common.response.Result;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.validation.FieldError;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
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
    public ResponseEntity<Result<?>> handleBusinessException(BusinessException e) {
        log.warn("业务异常: {}", e.getMessage());
        HttpStatus status = HttpStatus.resolve(e.getCode());
        if (Integer.valueOf(ApiBusinessCode.ACCESS_EXPIRED).equals(e.getCode())
                || Integer.valueOf(ApiBusinessCode.REFRESH_REJECTED).equals(e.getCode())) {
            status = HttpStatus.UNAUTHORIZED;
        } else if (Integer.valueOf(ApiBusinessCode.MODULE_DISABLED).equals(e.getCode())
                || Integer.valueOf(ApiBusinessCode.RATING_RESTRICTED).equals(e.getCode())) {
            status = HttpStatus.FORBIDDEN;
        } else if (Integer.valueOf(ApiBusinessCode.MAINTENANCE_MODE).equals(e.getCode())) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
        }
        if (status == null || (!status.is4xxClientError() && !status.is5xxServerError())) {
            status = HttpStatus.BAD_REQUEST;
        }
        Result<?> result = Result.error(e.getCode(), e.getMessage());
        result.setMessageKey(e.getMessageKey());
        if (e.getMessageKey() != null) {
            result.setMessage(ApiMessages.resolve(e.getMessageKey(), e.getMessageArguments(), e.getMessage()));
        }
        return ResponseEntity.status(status).body(result);
    }

    /**
     * @RequestBody 上的 @Valid 校验失败：把所有字段错误聚合成一行 message，便于前端展示。
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleValidation(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(this::formatFieldError)
                .collect(Collectors.joining("; "));
        log.warn("参数校验失败: {}", msg);
        return Result.error(400, msg.isEmpty() ? "参数校验失败" : msg);
    }

    /**
     * Controller 类标注 @Validated 时，@RequestParam / @PathVariable 上的约束失败走这里。
     */
    @ExceptionHandler(ConstraintViolationException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleConstraintViolation(ConstraintViolationException e) {
        String msg = e.getConstraintViolations().stream()
                .map(this::formatViolation)
                .collect(Collectors.joining("; "));
        log.warn("参数约束失败: {}", msg);
        return Result.error(400, msg.isEmpty() ? "参数校验失败" : msg);
    }

    /**
     * 请求体格式错误（JSON 解析失败、空 body 等）。返回 400 而非 500，避免暴露堆栈。
     *
     * <p>请求体直接读成领域值对象时（如主题设置），值对象在构造时自己校验，不合规抛的是业务异常、
     * 被 JSON 解析包了一层——按业务异常回给前端，用户能看到具体哪里不对，而不是一句「格式错误」。</p>
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Result<?>> handleNotReadable(HttpMessageNotReadableException e) {
        for (Throwable cause = e.getCause(); cause != null && cause != cause.getCause(); cause = cause.getCause()) {
            if (cause instanceof BusinessException business) return handleBusinessException(business);
        }
        log.warn("请求体解析失败 exceptionType={}", e.getMostSpecificCause().getClass().getSimpleName());
        return ResponseEntity.badRequest().body(Result.error(400, "请求体格式错误"));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleMissingParam(MissingServletRequestParameterException e) {
        return Result.error(400, "缺少必要参数：" + e.getParameterName());
    }

    /** 必填请求头缺失（如购买必须带的 Idempotency-Key）：是调用方的错，不是 500。 */
    @ExceptionHandler(MissingRequestHeaderException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleMissingHeader(MissingRequestHeaderException e) {
        return Result.error(400, "缺少必要请求头：" + e.getHeaderName());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return Result.error(400, "参数类型错误：" + e.getName());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Result<?> handleNoResourceFound(NoResourceFoundException e) {
        return Result.error(404, "接口不存在");
    }

    /**
     * 将未分类的参数异常转换为固定响应，避免向客户端披露内部类名和路径。
     * 业务校验通过 BusinessException 提供面向用户的错误信息。
     */
    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleIllegalArgument(IllegalArgumentException e) {
        log.warn("请求参数无效 exceptionType={}", e.getClass().getSimpleName());
        return Result.error(400, "请求参数无效");
    }

    /**
     * 方法上的 {@code @PreAuthorize} 拒绝、业务代码抛的 AccessDeniedException：原样交回 Spring Security。
     *
     * <p>该回 401 还是 403 看这个请求有没有登录——没登录要先登录（令牌过期还得回 40101 让客户端刷新），
     * 登录了才是无权操作。这个判断由 ExceptionTranslationFilter 来做，和 URL 规则的拒绝走同一条路
     * （config 包的 ApiAuthenticationEntryPoint / ApiAccessDeniedHandler 写响应）。
     * 在这里就地回 403，没登录的人就会看到「无权操作」。下面兜底的 Exception 处理会把它当成 500，所以这里要接住再抛。</p>
     */
    @ExceptionHandler(AccessDeniedException.class)
    public void handleAccessDenied(AccessDeniedException e) {
        throw e;
    }

    @ExceptionHandler({ExpiredJwtException.class, JwtException.class})
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public Result<?> handleJwtException(Exception e) {
        // 不需要打印堆栈，只打印消息即可，因为过期是正常现象
        log.warn("JWT 认证失败/过期 exceptionType={}", e.getClass().getSimpleName());
        return Result.error(401, "登录已过期，请重新登录");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Result<?> handleDataIntegrityViolation(DataIntegrityViolationException e) {
        log.warn("数据库约束冲突: {}", e.getMostSpecificCause().getClass().getSimpleName());
        return Result.error(409, "数据已存在或当前操作与现有数据冲突");
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Result<?> handleOptimisticLock(ObjectOptimisticLockingFailureException e) {
        log.warn("并发更新冲突: {}", e.getPersistentClassName());
        return Result.error(409, "数据已被其他请求修改，请刷新后重试");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    @ResponseStatus(HttpStatus.PAYLOAD_TOO_LARGE)
    public Result<?> handleMaxUploadSize(MaxUploadSizeExceededException e) {
        log.warn("上传文件超过服务端限制");
        return Result.error(413, "上传文件过大");
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleMethodValidation(HandlerMethodValidationException e) {
        log.warn("方法参数校验失败: {}", e.getMessage());
        return Result.error(400, "请求参数校验失败");
    }

    /**
     * 保留 ResponseStatusException 的 HTTP 状态和公开原因，以统一 Result 结构返回。
     */
    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public ResponseEntity<Result<?>> handleResponseStatus(org.springframework.web.server.ResponseStatusException e) {
        HttpStatus status = HttpStatus.resolve(e.getStatusCode().value());
        String reason = e.getReason();
        log.warn("ResponseStatusException status={} reason={}", e.getStatusCode().value(), reason);
        return ResponseEntity.status(status != null ? status : HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Result.error(e.getStatusCode().value(),
                        reason == null || reason.isBlank() ? "请求无法处理" : reason));
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR) // 标记为 500
    public Result<?> handleException(Exception e) {
        log.error("系统内部异常", e);
        return Result.error(500, "服务器开小差了，请稍后再试");
    }

    private String formatFieldError(FieldError err) {
        String defaultMessage = err.getDefaultMessage();
        return err.getField() + (defaultMessage != null ? ": " + defaultMessage : ": 校验失败");
    }

    private String formatViolation(ConstraintViolation<?> v) {
        String path = v.getPropertyPath() != null ? v.getPropertyPath().toString() : "param";
        // 取最后一段（方法名.参数名 → 参数名）
        int dot = path.lastIndexOf('.');
        if (dot >= 0 && dot < path.length() - 1) path = path.substring(dot + 1);
        return path + ": " + v.getMessage();
    }
}
