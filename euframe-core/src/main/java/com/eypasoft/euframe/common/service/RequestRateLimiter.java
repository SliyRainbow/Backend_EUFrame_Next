package com.eypasoft.euframe.common.service;

/**
 * 跨实例的固定窗口限流，供不依赖安全模块的业务模块使用（与 {@link ScheduledTaskRunner} 同一种 SPI 形式）。
 *
 * <p>实现是 euframe-security 的 Redis 限流器：Redis 不可用时退回单实例的本地窗口，而不是整体放行。</p>
 */
public interface RequestRateLimiter {

    /**
     * 在 {@code windowSeconds} 秒的窗口里，同一个 {@code key} 至多放行 {@code limit} 次。
     *
     * @param key 带业务前缀的限流键，如 {@code commerce:checkout:user:42}
     * @return 这一次是否放行
     */
    boolean tryAcquire(String key, int limit, long windowSeconds);
}
