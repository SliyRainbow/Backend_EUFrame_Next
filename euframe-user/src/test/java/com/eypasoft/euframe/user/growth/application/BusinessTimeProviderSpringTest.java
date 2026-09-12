package com.eypasoft.euframe.user.growth.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;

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

    /**
     * 该 bean 必须以 {@link BusinessClock} 的身份可被注入 —— 内容、论坛、存储模块就是靠这个
     * 契约拿「今天」的，它们不依赖 euframe-user，按具体类注入会在装配期失败。
     */
    @Test
    void isInjectableAsTheSharedBusinessClockContract() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            TestPropertyValues.of("app.business-time-zone=Asia/Shanghai").applyTo(context);
            context.register(BusinessTimeProvider.class);
            context.refresh();

            assertThat(context.getBean(BusinessClock.class)).isInstanceOf(BusinessTimeProvider.class);
        }
    }

    /**
     * 核心回归：`today()` 取业务时区的日历日，而不是 JVM 默认时区。
     *
     * <p>取 UTC 的 2026-07-27T16:30Z —— 此刻 UTC 还是 27 号，而 Asia/Shanghai（+08:00）
     * 已经是 28 号凌晨。旧实现用 {@code LocalDate.now()}，在 UTC 容器里会答 27 号，
     * 于是浏览去重的日界线比业务日历晚 8 小时翻篇，凌晨的清理任务又按另一套口径算 cutoff。</p>
     */
    @Test
    void todayFollowsBusinessZoneNotTheJvmDefault() {
        Clock utcInstantAfterShanghaiMidnight =
                Clock.fixed(Instant.parse("2026-07-27T16:30:00Z"), ZoneOffset.UTC);

        BusinessTimeProvider shanghai =
                new BusinessTimeProvider(utcInstantAfterShanghaiMidnight, ZoneId.of("Asia/Shanghai"));
        BusinessTimeProvider utc =
                new BusinessTimeProvider(utcInstantAfterShanghaiMidnight, ZoneOffset.UTC);

        assertThat(shanghai.today()).isEqualTo(LocalDate.of(2026, 7, 28));
        assertThat(utc.today()).isEqualTo(LocalDate.of(2026, 7, 27));
        // 同一瞬时、不同时区落在不同日历日——这正是 B19 想消除的歧义
        assertThat(shanghai.today()).isNotEqualTo(utc.today());
        assertThat(shanghai.now()).isEqualTo(utc.now());
    }
}
