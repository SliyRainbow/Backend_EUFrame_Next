package com.eypasoft.euframe.common.exception;

import com.eypasoft.euframe.common.response.Result;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlobalExceptionHandlerTest {

    @Test
    void mapsIllegalArgumentToBadRequestWithOriginalMessage() throws Exception {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        Result<?> result = handler.handleIllegalArgument(new IllegalArgumentException("配置包含未知字段"));
        Method method = GlobalExceptionHandler.class.getMethod("handleIllegalArgument", IllegalArgumentException.class);
        ResponseStatus responseStatus = method.getAnnotation(ResponseStatus.class);

        assertEquals(HttpStatus.BAD_REQUEST, responseStatus.value());
        assertEquals(400, result.getCode());
        assertEquals("配置包含未知字段", result.getMessage());
    }

    @Test
    void usesReadableFallbackWhenIllegalArgumentHasNoMessage() {
        Result<?> result = new GlobalExceptionHandler().handleIllegalArgument(new IllegalArgumentException());

        assertEquals(400, result.getCode());
        assertEquals("请求参数无效", result.getMessage());
    }

    @Test
    void preservesBusinessHttpStatusForConflict() {
        var response = new GlobalExceptionHandler().handleBusinessException(
                new BusinessException(409, "幂等键冲突")
        );

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals(409, response.getBody().getCode());
    }

    @Test
    void preservesResponseStatusExceptionSemanticsInsteadOfSwallowingAs500() {
        var response = new GlobalExceptionHandler().handleResponseStatus(
                new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND, "Legacy media URL is unavailable")
        );

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertEquals(404, response.getBody().getCode());
        assertEquals("Legacy media URL is unavailable", response.getBody().getMessage());
    }

    @Test
    void mapsUnknownApiPathToNotFound() throws Exception {
        Result<?> result = new GlobalExceptionHandler().handleNoResourceFound(
                new NoResourceFoundException(HttpMethod.GET, "/api/content/resources/1")
        );
        Method method = GlobalExceptionHandler.class.getMethod("handleNoResourceFound", NoResourceFoundException.class);
        ResponseStatus responseStatus = method.getAnnotation(ResponseStatus.class);

        assertEquals(HttpStatus.NOT_FOUND, responseStatus.value());
        assertEquals(404, result.getCode());
    }

    @Test
    void hidesDatabaseConstraintDetailsBehindConflictResponse() {
        Result<?> result = new GlobalExceptionHandler().handleDataIntegrityViolation(
                new DataIntegrityViolationException("duplicate key violates uk_user_email")
        );

        assertEquals(409, result.getCode());
        assertEquals("数据已存在或当前操作与现有数据冲突", result.getMessage());
    }

    @Test
    void mapsOversizedUploadToPayloadTooLarge() {
        Result<?> result = new GlobalExceptionHandler().handleMaxUploadSize(
                new MaxUploadSizeExceededException(5 * 1024 * 1024L)
        );

        assertEquals(413, result.getCode());
    }
}
