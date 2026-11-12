package com.eypasoft.euframe.user.identity.adapter.out.oauth;

import com.eypasoft.euframe.user.identity.application.port.out.QqOAuthTicketStore;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

@Repository
public class RedisQqOAuthTicketStore implements QqOAuthTicketStore {
    private static final DefaultRedisScript<Long> CONSUME_MATCHING = new DefaultRedisScript<>(
            "if redis.call('get',KEYS[1])==ARGV[1] then return redis.call('del',KEYS[1]) else return 0 end", Long.class);
    private final StringRedisTemplate redis;

    public RedisQqOAuthTicketStore(StringRedisTemplate redis) { this.redis = redis; }

    @Override public void save(String key, String payload, Duration lifetime) { redis.opsForValue().set(key, payload, lifetime); }
    @Override public Optional<String> consume(String key) { return Optional.ofNullable(redis.opsForValue().getAndDelete(key)); }

    @Override
    public Optional<String> consumeBound(String key, String browserState) {
        if (browserState == null || browserState.isBlank()) return Optional.empty();
        String saved = redis.opsForValue().get(key);
        if (saved == null) return Optional.empty();
        int separator = saved.indexOf(':');
        if (separator <= 0 || separator == saved.length() - 1 || !MessageDigest.isEqual(
                saved.substring(0, separator).getBytes(StandardCharsets.UTF_8), browserState.getBytes(StandardCharsets.UTF_8))) {
            return Optional.empty();
        }
        Long consumed = redis.execute(CONSUME_MATCHING, List.of(key), saved);
        return Long.valueOf(1).equals(consumed) ? Optional.of(saved.substring(separator + 1)) : Optional.empty();
    }
}
