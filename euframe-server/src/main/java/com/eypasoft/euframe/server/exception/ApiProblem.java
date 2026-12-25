package com.eypasoft.euframe.server.exception;

import com.eypasoft.euframe.common.exception.FailureReason;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;

import java.util.Locale;

/** RFC 9457 representation of the same failure reason that the use case or security filter selected. */
public record ApiProblem(String type, String title, int status, String detail, String code, String requestId) {
    static ApiProblem of(FailureReason reason, String messageKey, String fallback, Object[] arguments, String requestId) {
        String detail = fallback;
        if (messageKey != null || !Locale.CHINESE.getLanguage().equals(LocaleContextHolder.getLocale().getLanguage())) {
            detail = ApiMessages.resolve(messageKey == null ? reason.code() : messageKey, arguments, fallback);
        }
        HttpStatus status = HttpStatus.resolve(reason.status());
        return new ApiProblem("urn:euframe:problem:" + reason.code(), status == null ? "Request failed" : status.getReasonPhrase(),
                reason.status(), detail, reason.code(), requestId);
    }
}
