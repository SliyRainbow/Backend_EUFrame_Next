package com.eypasoft.euframe.server.exception;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.exception.FailureReason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class ApiProblemLocalizationTest {
    @AfterEach void clearLocale() { LocaleContextHolder.resetLocaleContext(); }

    @Test void businessKeyHasLocalizedMessageWithoutChangingProtocolCode() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        var response = new GlobalExceptionHandler().handleBusinessException(
                new BusinessException(400, "auth.invalid_credentials", "账号或密码错误"));
        assertThat(response.getBody().status()).isEqualTo(400);
        assertThat(response.getBody().code()).isEqualTo("auth.invalid_credentials");
        assertThat(response.getBody().detail()).isEqualTo("Incorrect account or password");
    }

    @Test void newlyTranslatedAuthAndMessageKeysResolveToEnglishUnderLocaleUs() {
        LocaleContextHolder.setLocale(Locale.US);

        ApiProblem messageDisabled = ApiProblem.of(
                FailureReason.MODULE_DISABLED, "message.module_disabled", "站内私信功能暂未开放", new Object[0], "req-1");
        assertThat(messageDisabled.detail()).isEqualTo("Private messaging is currently disabled");
        assertThat(messageDisabled.code()).isEqualTo("system.module_disabled");

        ApiProblem accountConflict = ApiProblem.of(
                new FailureReason(409, "auth.account_conflict"), "auth.account_conflict", "用户名或邮箱已被占用", new Object[0], "req-2");
        assertThat(accountConflict.detail()).isEqualTo("This username or email address is already in use");
        assertThat(accountConflict.code()).isEqualTo("auth.account_conflict");

        ApiProblem emailTaken = ApiProblem.of(
                new FailureReason(409, "auth.email_taken"), "auth.email_taken", "该邮箱已被占用", new Object[0], "req-3");
        assertThat(emailTaken.detail()).isEqualTo("This email address is already in use");
        assertThat(emailTaken.code()).isEqualTo("auth.email_taken");

        ApiProblem usernameTaken = ApiProblem.of(
                new FailureReason(409, "auth.username_taken"), "auth.username_taken", "用户名已存在，请换一个试试", new Object[0], "req-4");
        assertThat(usernameTaken.detail()).isEqualTo("This username is already taken. Please try another");
        assertThat(usernameTaken.code()).isEqualTo("auth.username_taken");
    }

    @Test void genericExceptionHandlerFallbacksLocalizeUnderLocaleUsAndPreserveVaryHeader() throws Exception {
        LocaleContextHolder.setLocale(Locale.US);
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        var conflict = handler.handleDataIntegrityViolation(new DataIntegrityViolationException("uk_user_email"));
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(conflict.getHeaders().getVary()).contains(HttpHeaders.ACCEPT_LANGUAGE);
        assertThat(conflict.getBody().code()).isEqualTo("api.conflict");
        assertThat(conflict.getBody().detail()).isEqualTo("The data already exists or conflicts with existing records");

        var optimisticLock = handler.handleOptimisticLock(new ObjectOptimisticLockingFailureException("Order", 1L));
        assertThat(optimisticLock.getStatusCode().value()).isEqualTo(409);
        assertThat(optimisticLock.getBody().detail())
                .isEqualTo("The data was modified by another request. Please refresh and try again");

        var missingParam = handler.handleMissingParam(new MissingServletRequestParameterException("page", "int"));
        assertThat(missingParam.getStatusCode().value()).isEqualTo(400);
        assertThat(missingParam.getBody().code()).isEqualTo("api.invalid_request");
        assertThat(missingParam.getBody().detail()).isEqualTo("Missing required parameter: page");

        MethodParameter parameter = new MethodParameter(
                ApiProblemLocalizationTest.class.getDeclaredMethod("sampleEndpoint", String.class), 0);
        var missingHeader = handler.handleMissingHeader(new MissingRequestHeaderException("Idempotency-Key", parameter));
        assertThat(missingHeader.getStatusCode().value()).isEqualTo(400);
        assertThat(missingHeader.getBody().detail()).isEqualTo("Missing required header: Idempotency-Key");

        var rateLimited = handler.handleBusinessException(
                new BusinessException(429, "commerce.rate_limited", "操作过于频繁，请稍后再试"));
        assertThat(rateLimited.getStatusCode().value()).isEqualTo(429);
        assertThat(rateLimited.getBody().detail()).isEqualTo("Too many requests. Please try again later");

        var internalError = handler.handleException(new RuntimeException("boom"));
        assertThat(internalError.getStatusCode().value()).isEqualTo(500);
        assertThat(internalError.getBody().code()).isEqualTo("api.unavailable");
        assertThat(internalError.getBody().detail()).isEqualTo("Something went wrong on our end. Please try again later");
    }

    @SuppressWarnings("unused")
    private void sampleEndpoint(String idempotencyKey) {
        // Used only to build a MethodParameter instance for MissingRequestHeaderException.
    }
}
