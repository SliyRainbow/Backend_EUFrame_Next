package com.eypasoft.euframe.server.exception;

import com.eypasoft.euframe.common.exception.FailureReason;

import com.eypasoft.euframe.common.exception.BusinessException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.lang.reflect.Method;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GlobalExceptionHandlerTest {

    @BeforeEach
    void useChineseRequestLocale() {
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
    }

    @AfterEach
    void clearRequestLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    void refreshRejectionUsesUnauthorizedHttpStatusAndKeepsBusinessCode() {
        var response = new GlobalExceptionHandler().handleBusinessException(new BusinessException(FailureReason.REFRESH_REJECTED, "expired"));
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        assertEquals("auth.refresh_rejected", response.getBody().code());
    }

    @Test
    void mapsIllegalArgumentToFixedMessageWithoutInternalDetailLeak() throws Exception {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        // B39：库代码的 IAE 消息（类名/路径）不下发，只回固定文案。
        ResponseEntity<ApiProblem> result = handler.handleIllegalArgument(
                new IllegalArgumentException("cannot parse uri com.example.Internal#detail"));

        assertEquals(HttpStatus.BAD_REQUEST, result.getStatusCode());
        assertEquals(400, result.getBody().status());
        assertEquals("请求参数无效", result.getBody().detail());
    }

    @Test
    void usesReadableFallbackWhenIllegalArgumentHasNoMessage() {
        ResponseEntity<ApiProblem> result = new GlobalExceptionHandler().handleIllegalArgument(new IllegalArgumentException());

        assertEquals(400, result.getBody().status());
        assertEquals("请求参数无效", result.getBody().detail());
    }

    /** 该回 401 还是 403 要看请求有没有登录：原样交回 Spring Security 判断，不在这里就地回 403 */
    @Test
    void accessDeniedIsHandedBackToSpringSecurity() {
        var denied = new org.springframework.security.access.AccessDeniedException("Access is denied");

        var thrown = assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> new GlobalExceptionHandler().handleAccessDenied(denied));

        assertSame(denied, thrown);
    }

    @Test
    void preservesBusinessHttpStatusForConflict() {
        var response = new GlobalExceptionHandler().handleBusinessException(
                new BusinessException(409, "幂等键冲突")
        );

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals(409, response.getBody().status());
    }

    @Test
    void preservesResponseStatusExceptionSemanticsInsteadOfSwallowingAs500() {
        var response = new GlobalExceptionHandler().handleResponseStatus(
                new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND, "Legacy media URL is unavailable")
        );

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertEquals(404, response.getBody().status());
        assertEquals("Legacy media URL is unavailable", response.getBody().detail());
    }

    @Test
    void mapsUnknownApiPathToNotFound() throws Exception {
        ResponseEntity<ApiProblem> result = new GlobalExceptionHandler().handleNoResourceFound(
                new NoResourceFoundException(HttpMethod.GET, "/api/v1/content/resources/1", "/api/v1/content/resources/1")
        );

        assertEquals(HttpStatus.NOT_FOUND, result.getStatusCode());
        assertEquals(404, result.getBody().status());
    }

    @Test
    void hidesDatabaseConstraintDetailsBehindConflictResponse() {
        ResponseEntity<ApiProblem> result = new GlobalExceptionHandler().handleDataIntegrityViolation(
                new DataIntegrityViolationException("duplicate key violates uk_user_email")
        );

        assertEquals(409, result.getBody().status());
        assertEquals("数据已存在或当前操作与现有数据冲突", result.getBody().detail());
    }

    @Test
    void mapsOversizedUploadToPayloadTooLarge() {
        ResponseEntity<ApiProblem> result = new GlobalExceptionHandler().handleMaxUploadSize(
                new MaxUploadSizeExceededException(5 * 1024 * 1024L)
        );

        assertEquals(413, result.getBody().status());
    }

    @Test
    void aMissingRequiredHeaderIsTheCallersMistake() throws Exception {
        Method handler = GlobalExceptionHandler.class.getMethod("handleMissingHeader", MissingRequestHeaderException.class);
        MethodParameter parameter = new MethodParameter(
                GlobalExceptionHandlerTest.class.getDeclaredMethod("purchase", String.class), 0);

        ResponseEntity<ApiProblem> result = new GlobalExceptionHandler().handleMissingHeader(
                new MissingRequestHeaderException("Idempotency-Key", parameter));

        assertEquals(400, result.getBody().status());
        assertEquals("缺少必要请求头：Idempotency-Key", result.getBody().detail());
        assertEquals(HttpStatus.BAD_REQUEST, result.getStatusCode());
    }

    /** 请求体直接读成值对象时，值对象构造时的校验失败被 JSON 解析包了一层：按那条业务错误回，带着错误标识。 */
    @Test
    void aValueObjectRefusingWhileTheBodyIsReadIsReportedAsThatBusinessError() {
        var refused = new BusinessException(400, "theme.color_invalid", "颜色要写成 #rrggbb");
        var wrapped = new HttpMessageNotReadableException("JSON parse error",
                new IllegalStateException("value instantiation failed", refused), new MockHttpInputMessage(new byte[0]));

        var response = new GlobalExceptionHandler().handleNotReadable(wrapped);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("theme.color_invalid", response.getBody().code());
        assertEquals("颜色要写成 #rrggbb", response.getBody().detail());
    }

    @Test
    void anUnreadableBodyStaysAPlainFormatError() {
        var wrapped = new HttpMessageNotReadableException("JSON parse error",
                new IllegalStateException("Unexpected character"), new MockHttpInputMessage(new byte[0]));

        var response = new GlobalExceptionHandler().handleNotReadable(wrapped);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("请求体格式错误", response.getBody().detail());
    }

    @SuppressWarnings("unused")
    private void purchase(String idempotencyKey) {
        // 只用来造一个 MethodParameter
    }
}
