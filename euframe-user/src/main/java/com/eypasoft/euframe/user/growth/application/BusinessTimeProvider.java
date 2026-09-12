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
 * Provides absolute instants while retaining an explicit zone for calendar-based business rules.
 *
 * <p>实现 {@link BusinessClock}：内容、论坛、存储模块通过该接口取「今天」，不必为此在编译期
 * 依赖用户模块。本类额外提供 {@link #formatMinute(Instant)} 供成长模块展示用，
 * 属于用户域的展示细节，不进共享契约。</p>
 *
 * <p>类的物理位置（{@code user.growth.application}）是历史遗留——业务时钟其实是站点级能力，
 * 更合适的归属是系统模块。迁移会牵动 {@code UserGrowthService} 与其测试，为避免把
 * 「行为变更」和「模块搬迁」混在同一次提交里，暂留原处。</p>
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
