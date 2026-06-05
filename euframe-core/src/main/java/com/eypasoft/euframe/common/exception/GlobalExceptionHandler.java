package com.eypasoft.euframe.common.exception;

import com.eypasoft.euframe.common.response.Result;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BusinessException.class)
    public Result<?> handleBusinessException(BusinessException e) {
        log.warn("业务异常: {}", e.getMessage());
        return Result.error(e.getCode(), e.getMessage());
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

    @ExceptionHandler({ExpiredJwtException.class, JwtException.class})
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public Result<?> handleJwtException(Exception e) {
        // 不需要打印堆栈，只打印消息即可，因为过期是正常现象
        log.warn("JWT 认证失败/过期: {}", e.getMessage());
        return Result.error(401, "登录已过期，请重新登录");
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
