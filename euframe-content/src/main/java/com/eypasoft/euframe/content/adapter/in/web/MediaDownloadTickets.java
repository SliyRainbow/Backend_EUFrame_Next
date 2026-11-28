package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.BrowserSession;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

/** Local-storage downloads also require one authorization; a public content URL is never a download grant. */
@Component
public class MediaDownloadTickets {
    private static final Duration LIFETIME = Duration.ofMinutes(5);
    private static final String PREFIX = "media:download:ticket:";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DefaultRedisScript<Long> CONSUME = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);
    private final StringRedisTemplate redis;

    public MediaDownloadTickets(StringRedisTemplate redis) { this.redis = redis; }

    public Grant issue(long assetId, BrowserSession session) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        redis.opsForValue().set(PREFIX + ticket, binding(assetId, session), LIFETIME);
        return new Grant(ticket, Instant.now().plus(LIFETIME));
    }

    /** 元数据探测仅校验绑定；成功返回正文前仍须原子核销。 */
    public boolean matches(long assetId, BrowserSession session, String ticket) {
        return wellFormed(ticket) && binding(assetId, session).equals(redis.opsForValue().get(PREFIX + ticket));
    }

    static boolean wellFormed(String ticket) {
        return ticket != null && ticket.matches("[A-Za-z0-9_-]{43}");
    }

    public boolean consume(long assetId, BrowserSession session, String ticket) {
        if (!wellFormed(ticket)) return false;
        return Long.valueOf(1).equals(redis.execute(CONSUME, List.of(PREFIX + ticket), binding(assetId, session)));
    }

    private static String binding(long assetId, BrowserSession session) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(session.value().getBytes(StandardCharsets.UTF_8));
            return assetId + ":" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public record Grant(String ticket, Instant expiresAt) {}
}
