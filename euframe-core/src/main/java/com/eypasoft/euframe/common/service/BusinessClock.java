package com.eypasoft.euframe.common.service;

import java.time.Instant;
import java.time.LocalDate;

/**
 * 跨模块共享的业务时钟：以**配置的业务时区**（{@code app.business-time-zone}，缺省
 * {@code Asia/Shanghai}）判定「今天」，而不是 JVM 默认时区。
 *
 * <p><b>为什么需要这个契约</b>：签到、任务这类成长业务一开始就走 {@code BusinessTimeProvider}
 * 按业务时区取日期，但内容/论坛的浏览去重与其清理任务直接用了 {@code LocalDate.now()}
 * （JVM 默认时区）。两套口径在开发机上恰好一致（都是东八区）所以看不出问题；
 * 一旦部署到 UTC 机器，「今天」会在当地早上 8 点才翻篇，而凌晨 4:40/4:55 的清理任务
 * 又按另一套口径算 cutoff，可能删掉业务上仍算「今天」的去重标记。</p>
 *
 * <p>接口放在 euframe-core（框架无关，只依赖 JDK），实现由具体模块以 Spring bean 提供，
 * 与 {@link RuntimeSettingsProvider} 同一模式——这样内容、论坛、存储模块无需为了取一个
 * 「今天」而在编译期依赖用户模块。</p>
 *
 * <p>注意：这里只覆盖「日历日」语义。纯时间戳（审计字段、TTL 计算）继续用
 * {@code Instant.now()} 即可，它与时区无关。</p>
 */
public interface BusinessClock {

    /** 当前瞬时时间。与时区无关，等价于 {@code Instant.now()}，提供出来是为了可替换时钟做测试。 */
    Instant now();

    /** 业务时区下的今天。所有「按天」的判定（去重、配额、日界线）都应当用它。 */
    LocalDate today();

    /** 业务时区下某一天的起始瞬时，用于把日历日换算成时间戳区间。 */
    Instant startOfDay(LocalDate date);
}
