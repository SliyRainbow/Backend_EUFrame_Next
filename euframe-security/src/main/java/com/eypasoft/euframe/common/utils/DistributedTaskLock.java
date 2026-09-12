package com.eypasoft.euframe.common.utils;

import lombok.extern.slf4j.Slf4j;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Redis-backed lease for scheduled jobs.
 *
 * <p>The lease is acquired atomically with {@code SET NX EX} and released only
 * when the value still belongs to this process. A Redis outage skips the job;
 * maintenance is retried on the next schedule tick. The fixed lease does not
 * renew automatically, so tasks must remain bounded and idempotent.</p>
 */
@Slf4j
@Component
public class DistributedTaskLock implements ScheduledTaskRunner {

    /**
     * Redis ACL already grants the application the cache namespace. Keep the
     * task-lock keys in a dedicated child namespace so a fresh deployment does
     * not silently skip every scheduled job because its ACL was not migrated.
     */
    static final String KEY_PREFIX = "euframe:cache:v1:task-lock:";
    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then "
                    + "return redis.call('del', KEYS[1]) else return 0 end", Long.class);

    private final StringRedisTemplate redis;

    public DistributedTaskLock(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * Runs {@code task} only when this instance owns the lease.
     *
     * @return {@code true} when the task was executed, {@code false} when another
     * instance owns the lease or Redis is unavailable
     */
    @Override
    public boolean tryRun(String taskName, Duration lease, Runnable task) {
        if (taskName == null || taskName.isBlank()) throw new IllegalArgumentException("task name is required");
        if (lease == null || lease.isNegative() || lease.isZero()) throw new IllegalArgumentException("task lease must be positive");
        if (task == null) throw new IllegalArgumentException("task is required");

        String key = KEY_PREFIX + taskName.trim();
        String token = UUID.randomUUID().toString();
        Boolean acquired;
        try {
            acquired = redis.opsForValue().setIfAbsent(key, token, lease);
        } catch (RuntimeException exception) {
            log.error("Scheduled task lock unavailable; skipping task={}", taskName, exception);
            return false;
        }
        if (!Boolean.TRUE.equals(acquired)) return false;

        try {
            task.run();
            return true;
        } finally {
            try {
                redis.execute(RELEASE_SCRIPT, List.of(key), token);
            } catch (RuntimeException exception) {
                log.error("Scheduled task lock release failed; task={}", taskName, exception);
            }
        }
    }
}
