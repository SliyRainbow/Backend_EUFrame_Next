package com.eypasoft.euframe.security;

import com.eypasoft.euframe.common.service.RequestRateLimiter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Distributed fixed-window limiter with a bounded per-instance outage fallback. */
@Component
@Slf4j
public class RateLimiter implements RequestRateLimiter {

    private static final String KEY_PREFIX = "rate-limit:";
    private static final int MAX_LOCAL_KEYS = 100_000;
    private static final long FAILURE_LOG_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final DefaultRedisScript<Long> FIXED_WINDOW_SCRIPT = new DefaultRedisScript<>("""
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
                redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            return current
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final ConcurrentMap<String, LocalWindow> localWindows = new ConcurrentHashMap<>();
    private final AtomicLong nextCleanupNanos = new AtomicLong();
    private final AtomicLong nextFailureLogNanos = new AtomicLong();

    public RateLimiter(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public boolean tryAcquire(String key, int limit, long windowSeconds) {
        if (key == null || key.isBlank() || limit <= 0 || windowSeconds <= 0) return true;
        String fullKey = KEY_PREFIX + key;
        try {
            Long count = redisTemplate.execute(
                    FIXED_WINDOW_SCRIPT,
                    List.of(fullKey),
                    Long.toString(windowSeconds)
            );
            if (count != null) return count <= limit;
            logRedisFallback(key, null);
            return tryAcquireLocally(fullKey, limit, windowSeconds);
        } catch (DataAccessException exception) {
            logRedisFallback(key, exception);
            return tryAcquireLocally(fullKey, limit, windowSeconds);
        }
    }

    /**
     * 判断指定限流键当前计数是否已达到或超过阈值（不递增计数，适用于失败次数锁定的前置快速短路）。
     */
    public boolean isExhausted(String key, int limit) {
        if (key == null || key.isBlank() || limit <= 0) return false;
        String fullKey = KEY_PREFIX + key;
        try {
            String raw = redisTemplate.opsForValue().get(fullKey);
            if (raw == null) return false;
            return Long.parseLong(raw) >= limit;
        } catch (DataAccessException | NumberFormatException exception) {
            logRedisFallback(key, exception instanceof DataAccessException dae ? dae : null);
            LocalWindow window = localWindows.get(fullKey);
            return window != null && window.expiresAtNanos() > System.nanoTime() && window.count() >= limit;
        }
    }

    private boolean tryAcquireLocally(String key, int limit, long windowSeconds) {
        long now = System.nanoTime();
        cleanupExpiredWindows(now);
        if (!localWindows.containsKey(key) && localWindows.size() >= MAX_LOCAL_KEYS) {
            log.error("Local rate limiter capacity reached; rejecting new key namespace={}", namespace(key));
            return false;
        }

        long expiresAt = now + TimeUnit.SECONDS.toNanos(windowSeconds);
        boolean[] allowed = {false};
        localWindows.compute(key, (ignored, current) -> {
            if (current == null || current.expiresAtNanos() <= now) {
                allowed[0] = true;
                return new LocalWindow(expiresAt, 1);
            }
            if (current.count() >= limit) return current;
            allowed[0] = true;
            return new LocalWindow(current.expiresAtNanos(), current.count() + 1);
        });
        return allowed[0];
    }

    private void cleanupExpiredWindows(long now) {
        long scheduled = nextCleanupNanos.get();
        if (now < scheduled
                || !nextCleanupNanos.compareAndSet(scheduled, now + TimeUnit.MINUTES.toNanos(1))) return;
        localWindows.entrySet().removeIf(entry -> entry.getValue().expiresAtNanos() <= now);
    }

    private void logRedisFallback(String key, DataAccessException exception) {
        long now = System.nanoTime();
        long scheduled = nextFailureLogNanos.get();
        if (now < scheduled
                || !nextFailureLogNanos.compareAndSet(scheduled, now + FAILURE_LOG_INTERVAL_NANOS)) return;
        if (exception == null) {
            log.warn("Redis rate limiter returned no result; using local fallback for namespace={}", namespace(key));
        } else {
            log.warn("Redis rate limiter unavailable; using local fallback for namespace={}: {}",
                    namespace(key), exception.getMostSpecificCause().getMessage());
        }
    }

    private static String namespace(String key) {
        int separator = key.lastIndexOf(':');
        return separator > 0 ? key.substring(0, separator) : key;
    }

    private record LocalWindow(long expiresAtNanos, int count) { }
}
