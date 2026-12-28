package com.eypasoft.euframe.message.realtime.adapter.out.redis;

import com.eypasoft.euframe.message.realtime.application.port.out.SocketPresencePort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Redis-time leases. A room indexes each viewer's latest subscription expiry, so counts use
 * ZCOUNT without transferring room members. Per-viewer sets preserve other subscriptions
 * on unsubscribe. All keys expire independently of other viewers and share one hash slot.
 */
@Repository
public class RedisSocketPresenceStore implements SocketPresencePort {
    private static final String PREFIX = "{video-presence-v3}:";
    private static final DefaultRedisScript<List> SCRIPT = new DefaultRedisScript<>();
    static {
        SCRIPT.setLocation(new ClassPathResource("redis/socket-presence.lua"));
        SCRIPT.setResultType(List.class);
    }

    private final StringRedisTemplate redis;
    private final long leaseMillis;

    public RedisSocketPresenceStore(StringRedisTemplate redis,
                                   @Value("${app.websocket.presence-lease:PT90S}") Duration lease) {
        if (lease.toMillis() < 1) throw new IllegalArgumentException("Presence lease must be positive");
        this.redis = redis;
        this.leaseMillis = lease.toMillis();
    }

    @Override
    public boolean join(Subscription subscription) {
        return !execute("join", fields(subscription)).isEmpty();
    }

    @Override
    public String leave(String sessionId, String subscriptionId, Subscription known) {
        var arguments = new ArrayList<>(List.of(encode(sessionId), encode(subscriptionId)));
        if (known != null) arguments.addAll(List.of(encode(known.room()), encode(known.viewerId())));
        List<?> result = execute("leave", arguments);
        return result.isEmpty() ? null : decode(result.getFirst().toString());
    }

    @Override
    public Set<String> disconnect(String sessionId, Collection<Subscription> known) {
        Set<String> rooms = new LinkedHashSet<>();
        var arguments = new ArrayList<>(List.of(encode(sessionId)));
        known.forEach(subscription -> arguments.addAll(fields(subscription)));
        execute("disconnect", arguments).forEach(room -> rooms.add(decode(room.toString())));
        return rooms;
    }

    @Override
    public Collection<Subscription> renew(Collection<Subscription> subscriptions) {
        var batch = List.copyOf(subscriptions);
        var arguments = new ArrayList<String>();
        batch.forEach(subscription -> arguments.addAll(fields(subscription)));
        return execute("renew", arguments).stream()
                .map(index -> batch.get(((Number) index).intValue())).toList();
    }

    @Override
    public int count(String room) {
        List<?> result = execute("count", List.of(encode(room)));
        return Math.toIntExact(((Number) result.getFirst()).longValue());
    }

    @Override
    public Map<String, Integer> countBatch(Collection<String> rooms) {
        if (rooms.isEmpty()) return Map.of();
        List<String> batch = List.copyOf(new LinkedHashSet<>(rooms));
        var arguments = new ArrayList<String>(batch.size());
        for (String room : batch) {
            arguments.add(encode(room));
        }
        List<?> result = execute("countBatch", arguments);
        if (result.size() != batch.size()) {
            throw new IllegalStateException("Presence countBatch returned mismatched result size");
        }
        Map<String, Integer> counts = new LinkedHashMap<>(batch.size());
        for (int i = 0; i < batch.size(); i++) {
            counts.put(batch.get(i), Math.toIntExact(((Number) result.get(i)).longValue()));
        }
        return counts;
    }

    @Override
    public void purge(String room) {
        execute("purge", List.of(encode(room)));
    }

    private List<?> execute(String action, List<String> fields) {
        var arguments = new ArrayList<String>();
        arguments.add(action);
        arguments.add(Long.toString(leaseMillis));
        arguments.addAll(fields);
        List<?> result = redis.execute(SCRIPT, List.of(PREFIX), arguments.toArray());
        if (result == null) throw new IllegalStateException("Presence update returned no result");
        return result;
    }

    private static List<String> fields(Subscription subscription) {
        return List.of(encode(subscription.room()), encode(subscription.sessionId()),
                encode(subscription.subscriptionId()), encode(subscription.viewerId()));
    }

    private static String encode(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Presence identifiers must not be blank");
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String value) {
        return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
    }
}
