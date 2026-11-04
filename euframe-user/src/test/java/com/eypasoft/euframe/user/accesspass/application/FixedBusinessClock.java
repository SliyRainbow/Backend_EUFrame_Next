package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.common.service.BusinessClock;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** 停在某一刻的业务时钟，业务时区与生产缺省一致（Asia/Shanghai）。 */
public final class FixedBusinessClock implements BusinessClock {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final Instant now;

    public FixedBusinessClock(Instant now) {
        this.now = now;
    }

    @Override
    public Instant now() {
        return now;
    }

    @Override
    public LocalDate today() {
        return LocalDate.ofInstant(now, ZONE);
    }

    @Override
    public Instant startOfDay(LocalDate date) {
        return date.atStartOfDay(ZONE).toInstant();
    }
}
