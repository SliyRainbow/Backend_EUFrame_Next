package com.eypasoft.euframe.common.exception;

import com.eypasoft.euframe.common.response.Result;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class ApiMessageAdviceTest {
    @AfterEach void clearLocale() { LocaleContextHolder.resetLocaleContext(); }

    @Test void businessKeyHasLocalizedMessageWithoutChangingProtocolCode() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        var response = new GlobalExceptionHandler().handleBusinessException(
                new BusinessException(400, "auth.invalid_credentials", "账号或密码错误"));
        assertThat(response.getBody().getCode()).isEqualTo(400);
        assertThat(response.getBody().getMessageKey()).isEqualTo("auth.invalid_credentials");
        assertThat(response.getBody().getMessage()).isEqualTo("Incorrect account or password");
    }

    @Test void legacyResponsesHaveSafeFallbackAndVaryByLanguage() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        var response = new MockHttpServletResponse();
        var serverResponse = new ServletServerHttpResponse(response);
        var body = Result.error(409, "记录冲突");
        new ApiMessageAdvice().beforeBodyWrite(body, null, MediaType.APPLICATION_JSON, null, null,
                serverResponse);
        assertThat(body.getCode()).isEqualTo(409);
        assertThat(body.getMessageKey()).isEqualTo("api.conflict");
        assertThat(body.getMessage()).contains("data has changed");
        assertThat(serverResponse.getHeaders().getVary()).contains("Accept-Language");
    }

}
