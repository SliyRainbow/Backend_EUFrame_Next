package com.eypasoft.euframe.user.growth.application;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Provides absolute instants while retaining an explicit zone for calendar-based business rules. */
@Component
public class BusinessTimeProvider {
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

    public Instant now() {
        return clock.instant();
    }

    public LocalDate today() {
        return LocalDate.now(clock.withZone(businessZone));
    }

    public Instant startOfDay(LocalDate date) {
        return date.atStartOfDay(businessZone).toInstant();
    }

    public String formatMinute(Instant instant) {
        return DISPLAY_MINUTE.withZone(businessZone).format(instant);
    }
}
