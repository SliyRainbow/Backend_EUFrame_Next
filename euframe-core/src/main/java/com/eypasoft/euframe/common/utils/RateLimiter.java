package com.eypasoft.euframe.common.utils;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * 基于 Redis 的固定窗口限流。
 *
 * 设计：每个 key 对应一个计数器，第一次访问时 INCR 把值置为 1 并设置过期时间 = 窗口长度。
 * 后续访问继续 INCR，超出 limit 即拒绝。窗口到期 key 被 Redis 自动回收，下个窗口重新开始。
 *
 * 取舍：
 * - 不用 Bucket4j：避免新依赖，redis 已经在用
 * - 不用滑动窗口：实现复杂、Redis 操作多，换来的精度对登录/注册场景过剩
 * - 不用令牌桶：固定窗口在峰值边缘有 2x 突发的问题，但限流目的是防爆破/防滥用，
 *   攻击者真要集中在窗口切换点同时刷也无非多扛 1 倍流量，业务上可接受
 *
 * 用法：
 * <pre>
 *   if (!rateLimiter.tryAcquire("login:" + ip, 15, 60)) {
 *       throw new BusinessException(429, "请求太频繁，请稍后再试");
 *   }
 * </pre>
 */
@Component
public class RateLimiter {

    private static final String KEY_PREFIX = "rate-limit:";

    @Autowired
    private StringRedisTemplate redisTemplate;

    /**
     * 尝试占用一次配额。
     * @param key             限流键，调用方负责做命名空间，例如 "auth:login:ip:1.2.3.4"
     * @param limit           窗口内允许的最大次数
     * @param windowSeconds   窗口长度（秒）
     * @return                true 表示通过，false 表示已超限应被拒绝
     */
    public boolean tryAcquire(String key, int limit, long windowSeconds) {
        if (key == null || key.isBlank() || limit <= 0 || windowSeconds <= 0) return true;
        String fullKey = KEY_PREFIX + key;
        Long count = redisTemplate.opsForValue().increment(fullKey);
        if (count == null) return true; // redis 异常时不阻塞业务
        if (count == 1L) {
            // 仅在首次设置 TTL：避免每次 INCR 都 EXPIRE 把窗口无限延长
            redisTemplate.expire(fullKey, windowSeconds, TimeUnit.SECONDS);
        }
        return count <= limit;
    }
}
