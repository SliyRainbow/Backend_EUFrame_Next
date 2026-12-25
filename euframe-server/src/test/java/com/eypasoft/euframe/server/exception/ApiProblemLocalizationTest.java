package com.eypasoft.euframe.server.exception;

import com.eypasoft.euframe.common.exception.BusinessException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;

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

}
