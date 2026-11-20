package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.service.BusinessClock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/** 固定信息流集成测试的业务日期，避免跨日运行改变热度窗口。 */
final class FeedTestClock implements BusinessClock {
    static final FeedTestClock INSTANCE = new FeedTestClock();
    @Override public Instant now() { return Instant.parse("2026-06-20T00:00:00Z"); }
    @Override public LocalDate today() { return LocalDate.of(2026, 6, 20); }
    @Override public Instant startOfDay(LocalDate date) { return date.atStartOfDay(ZoneOffset.UTC).toInstant(); }
}
