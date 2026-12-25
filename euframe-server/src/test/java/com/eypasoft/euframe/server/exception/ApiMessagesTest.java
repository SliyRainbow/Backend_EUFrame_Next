package com.eypasoft.euframe.server.exception;

import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;

import java.io.InputStream;
import java.net.URL;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class ApiMessagesTest {
    @Test
    void translationsUseTheApplicationLoaderInsteadOfTheFirstRequestContextLoader() throws Exception {
        ClassLoader application = ApiMessagesTest.class.getClassLoader();
        ClassLoader requestLoader = new ClassLoader(application) {
            @Override
            public URL getResource(String name) {
                return name.startsWith("i18n/messages_en") ? null : super.getResource(name);
            }
        };
        // Give the static message source a fresh initialization, as on the first request.
        ClassLoader isolatedApplication = new ClassLoader(application) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.equals(ApiMessages.class.getName())) return super.loadClass(name, resolve);
                String resource = name.replace('.', '/') + ".class";
                try (InputStream input = application.getResourceAsStream(resource)) {
                    if (input == null) throw new ClassNotFoundException(name);
                    byte[] bytes = input.readAllBytes();
                    Class<?> type = defineClass(name, bytes, 0, bytes.length);
                    if (resolve) resolveClass(type);
                    return type;
                } catch (java.io.IOException exception) {
                    throw new ClassNotFoundException(name, exception);
                }
            }
        };
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try {
            Thread.currentThread().setContextClassLoader(requestLoader);
            Class<?> messages = Class.forName(ApiMessages.class.getName(), true, isolatedApplication);
            var resolve = messages.getDeclaredMethod("resolve", String.class, Object[].class, String.class);
            resolve.setAccessible(true);
            for (Locale locale : new Locale[]{Locale.ENGLISH, Locale.SIMPLIFIED_CHINESE, Locale.US, Locale.ENGLISH}) {
                LocaleContextHolder.setLocale(locale);
                assertThat(resolve.invoke(null, "api.authentication_required", new Object[0], "fallback"))
                        .as("message language for %s", locale)
                        .isEqualTo(locale.getLanguage().equals("en") ? "Please sign in" : "请先登录");
            }
        } finally {
            LocaleContextHolder.resetLocaleContext();
            Thread.currentThread().setContextClassLoader(previous);
        }
    }
}
