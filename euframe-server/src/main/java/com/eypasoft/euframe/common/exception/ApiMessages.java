package com.eypasoft.euframe.common.exception;

import org.springframework.context.support.ReloadableResourceBundleMessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.io.DefaultResourceLoader;

/** Locale is request-bound; translation resources use the application loader and an isolated cache. */
final class ApiMessages {
    private static final ReloadableResourceBundleMessageSource MESSAGES = new ReloadableResourceBundleMessageSource();
    static {
        MESSAGES.setResourceLoader(new DefaultResourceLoader(ApiMessages.class.getClassLoader()));
        MESSAGES.setBasename("classpath:/i18n/messages");
        MESSAGES.setDefaultEncoding("UTF-8");
        MESSAGES.setFallbackToSystemLocale(false);
        MESSAGES.setDefaultLocale(java.util.Locale.SIMPLIFIED_CHINESE);
    }
    private ApiMessages() { }

    static String resolve(String key, Object[] arguments, String fallback) {
        return MESSAGES.getMessage(key, arguments, fallback, LocaleContextHolder.getLocale());
    }
}
