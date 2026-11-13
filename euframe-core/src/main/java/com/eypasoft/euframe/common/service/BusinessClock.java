package com.eypasoft.euframe.common.service;

import java.time.Instant;
import java.time.LocalDate;

/**
 * 供签到、按日配额与浏览去重复用的业务时钟契约。
 *
 * <p>日历日及日界线使用配置项 {@code app.business-time-zone}，默认 {@code Asia/Shanghai}，
 * 与 JVM 默认时区无关。审计时间戳和持续时长仍使用绝对时间。</p>
 */
public interface BusinessClock {

    /** 当前瞬时时间。与时区无关，等价于 {@code Instant.now()}，提供出来是为了可替换时钟做测试。 */
    Instant now();

    /** 业务时区下的今天。所有「按天」的判定（去重、配额、日界线）都应当用它。 */
    LocalDate today();

    /** 业务时区下某一天的起始瞬时，用于把日历日换算成时间戳区间。 */
    Instant startOfDay(LocalDate date);
}
