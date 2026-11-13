package com.eypasoft.euframe.user.growth.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 提供业务时区下的日期、日界线和成长记录展示时间。
 *
 * <p>跨模块调用通过 {@link BusinessClock} 获取日历语义；{@link #formatMinute(Instant)}
 * 仅供成长记录展示。时区由 {@code app.business-time-zone} 配置，绝对时间使用 UTC 时钟。</p>
 */
@Component
public class BusinessTimeProvider implements BusinessClock {
    private static final DateTimeFormatter DISPLAY_MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final Clock clock;
    private final ZoneId businessZone;

    @Autowired
    public BusinessTimeProvider(@Value("${app.business-time-zone:Asia/Shanghai}") String businessZone) {
        this(Clock.systemUTC(), ZoneId.of(businessZone));
    }

    BusinessTimeProvider(Clock clock, ZoneId businessZone) {
        this.clock = clock;
        this.businessZone = businessZone;
    }

    @Override
    public Instant now() {
        return clock.instant();
    }

    @Override
    public LocalDate today() {
        return LocalDate.now(clock.withZone(businessZone));
    }

    @Override
    public Instant startOfDay(LocalDate date) {
        return date.atStartOfDay(businessZone).toInstant();
    }

    public String formatMinute(Instant instant) {
        return DISPLAY_MINUTE.withZone(businessZone).format(instant);
    }
}
