package com.eypasoft.euframe.common.exception;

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
        if (status == null || (!status.is4xxClientError() && !status.is5xxServerError())) {
            status = HttpStatus.BAD_REQUEST;
        }
        return ResponseEntity.status(status).body(Result.error(e.getCode(), e.getMessage()));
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
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleNotReadable(HttpMessageNotReadableException e) {
        log.warn("请求体解析失败: {}", e.getMostSpecificCause().getMessage());
        return Result.error(400, "请求体格式错误");
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleMissingParam(MissingServletRequestParameterException e) {
        return Result.error(400, "缺少必要参数：" + e.getParameterName());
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

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<?> handleIllegalArgument(IllegalArgumentException e) {
        String msg = e.getMessage();
        log.warn("请求参数无效: {}", msg);
        return Result.error(400, msg == null || msg.isBlank() ? "请求参数无效" : msg);
    }

    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public Result<?> handleAccessDenied(AccessDeniedException e) {
        log.warn("访问被拒绝: {}", e.getMessage());
        return Result.error(403, e.getMessage() == null || e.getMessage().isBlank()
                ? "无权执行当前操作" : e.getMessage());
    }

    @ExceptionHandler({ExpiredJwtException.class, JwtException.class})
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public Result<?> handleJwtException(Exception e) {
        // 不需要打印堆栈，只打印消息即可，因为过期是正常现象
        log.warn("JWT 认证失败/过期: {}", e.getMessage());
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
     * ResponseStatusException 必须先于 Exception 兜底匹配（B38）：控制器用它表达
     * 400/404 等精确语义（如媒体 disposition 参数非法、legacy URL 不可用），
     * 落进兜底会变成 500 + 错误文案，契约语义被改写并制造告警噪音。
     * 响应体统一为 Result 信封，保留原始状态码与 reason。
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
