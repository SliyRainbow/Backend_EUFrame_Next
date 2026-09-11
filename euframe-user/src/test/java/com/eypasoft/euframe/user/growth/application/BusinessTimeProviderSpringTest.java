package com.eypasoft.euframe.user.growth.application;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessTimeProviderSpringTest {

    @Test
    void createsBeanWithConfiguredBusinessTimeZone() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            TestPropertyValues.of("app.business-time-zone=Asia/Shanghai").applyTo(context);
            context.register(BusinessTimeProvider.class);
            context.refresh();

            BusinessTimeProvider time = context.getBean(BusinessTimeProvider.class);

            assertThat(time.startOfDay(LocalDate.of(2026, 7, 28)))
                    .isEqualTo(Instant.parse("2026-07-27T16:00:00Z"));
        }
    }
}
