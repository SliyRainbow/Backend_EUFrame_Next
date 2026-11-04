package com.eypasoft.euframe.common.exception;

import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.context.i18n.LocaleContextHolder;

/** Locale is request-bound. The resource bundle is immutable and holds no request/session data. */
final class ApiMessages {
    private static final ResourceBundleMessageSource MESSAGES = new ResourceBundleMessageSource();
    static {
        MESSAGES.setBasename("i18n/messages");
        MESSAGES.setDefaultEncoding("UTF-8");
        MESSAGES.setFallbackToSystemLocale(false);
        MESSAGES.setDefaultLocale(java.util.Locale.SIMPLIFIED_CHINESE);
    }
    private ApiMessages() { }

    static String resolve(String key, Object[] arguments, String fallback) {
        return MESSAGES.getMessage(key, arguments, fallback, LocaleContextHolder.getLocale());
    }
}
