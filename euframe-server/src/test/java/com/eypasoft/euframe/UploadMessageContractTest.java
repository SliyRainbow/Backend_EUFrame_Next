package com.eypasoft.euframe;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import java.util.Locale;
import static org.assertj.core.api.Assertions.assertThat;

/** Verifies the upload feature's errors through the shared localization boundary. */
class UploadMessageContractTest {
    @AfterEach void clearLocale() { LocaleContextHolder.resetLocaleContext(); }

    @Test void uploadValidationRetainsActionableFormatAndSizeReasonsInBothLanguages() {
        var settings = org.mockito.Mockito.mock(com.eypasoft.euframe.common.service.RuntimeSettingsProvider.class);
        org.mockito.Mockito.when(settings.uploadPolicy()).thenReturn(new com.eypasoft.euframe.common.model.UploadPolicy(
                java.util.Map.of(com.eypasoft.euframe.common.model.UploadCategory.IMAGE,
                        new com.eypasoft.euframe.common.model.UploadPolicy.Rule(java.util.List.of("png"), 1024 * 1024))));
        var validator = new com.eypasoft.euframe.content.application.command.MediaUploadPolicyValidator(settings);
        var format = org.junit.jupiter.api.Assertions.assertThrows(BusinessException.class, () -> validator.validate(
                com.eypasoft.euframe.content.domain.model.MediaKind.IMAGE, null, "example.exe", 100));
        var size = org.junit.jupiter.api.Assertions.assertThrows(BusinessException.class, () -> validator.validate(
                com.eypasoft.euframe.content.domain.model.MediaKind.IMAGE, null, "example.png", 2 * 1024 * 1024));
        for (Locale locale : java.util.List.of(Locale.SIMPLIFIED_CHINESE, Locale.ENGLISH)) {
            LocaleContextHolder.setLocale(locale);
            var handler = new GlobalExceptionHandler();
            var response = handler.handleBusinessException(format);
            assertThat(response.getStatusCode().value()).isEqualTo(400);
            assertThat(response.getBody().getMessageKey()).isEqualTo("upload.extension_disabled");
            assertThat(response.getBody().getMessage()).contains("exe", "png");
            assertThat(handler.handleBusinessException(size).getBody().getMessage()).contains("1 MB");
            var unavailable = handler.handleBusinessException(new BusinessException(503, "upload.policy_unavailable", "unavailable"));
            assertThat(unavailable.getStatusCode().value()).isEqualTo(503);
            assertThat(unavailable.getBody().getMessage()).isNotEqualTo("unavailable");
        }
    }
}
