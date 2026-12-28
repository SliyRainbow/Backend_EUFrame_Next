package com.eypasoft.euframe.message.realtime.application;

import com.eypasoft.euframe.message.realtime.application.port.out.SocketPresencePort;
import com.eypasoft.euframe.message.realtime.application.port.out.SocketPresencePort.Subscription;
import com.eypasoft.euframe.message.realtime.application.port.out.SocketConnectionPort;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Counts distinct viewers across subscriptions and nodes. Each node renews only its own
 * live subscriptions; lost disconnect events or node failure stop contributing after the lease.
 * Redis failures propagate to reads. Renewals retry on the next tick.
 */
@Service
public class SocketStatsService {
    private static final Logger LOG = LoggerFactory.getLogger(SocketStatsService.class);
    private static final int RENEW_BATCH_SIZE = 256;
    private static final int COUNT_BATCH_SIZE = 256;
    private final SocketPresencePort presence;
    private final SocketConnectionPort connections;
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, Subscription>> local = new ConcurrentHashMap<>();

    public SocketStatsService(SocketPresencePort presence, SocketConnectionPort connections) {
        this.presence = presence;
        this.connections = connections;
    }

    /** Duplicate events replace the same membership, never another subscription. */
    public void handleJoin(String rid, String sid, String subId, String uid) {
        if (!connections.isOpen(sid)) return;
        Subscription subscription = new Subscription(rid, sid, subId, uid);
        local.compute(sid, (ignored, subscriptions) -> {
            ConcurrentHashMap<String, Subscription> active = subscriptions == null ? new ConcurrentHashMap<>() : subscriptions;
            active.put(subId, subscription);
            return active;
        });
        // Retain the live transport on an infrastructure failure so renewal can restore lost cache data.
        if (!presence.join(subscription)) forget(subscription);
    }

    public String handleLeave(String sid, String subId) {
        Subscription[] known = new Subscription[1];
        local.computeIfPresent(sid, (ignored, subscriptions) -> {
            known[0] = subscriptions.remove(subId);
            return subscriptions.isEmpty() ? null : subscriptions;
        });
        return presence.leave(sid, subId, known[0]);
    }

    public Set<String> handleDisconnect(String sid) {
        Map<String, Subscription> known = local.remove(sid);
        return presence.disconnect(sid, known == null ? List.of() : List.copyOf(known.values()));
    }

    /** Each Redis command renews at most 256 subscriptions, drawn only from active local sockets. */
    public Set<String> renewLeases() {
        Set<String> rooms = new HashSet<>();
        List<String> closedSessions = new ArrayList<>();
        List<Subscription> activeSubscriptions = new ArrayList<>();
        for (Map.Entry<String, ConcurrentHashMap<String, Subscription>> entry : local.entrySet()) {
            String sid = entry.getKey();
            if (!connections.isOpen(sid)) {
                closedSessions.add(sid);
            } else {
                activeSubscriptions.addAll(entry.getValue().values());
            }
        }
        for (String sid : closedSessions) {
            rooms.addAll(handleDisconnect(sid));
        }
        var rejected = new ArrayList<Subscription>();
        for (int start = 0; start < activeSubscriptions.size(); start += RENEW_BATCH_SIZE) {
            int end = Math.min(start + RENEW_BATCH_SIZE, activeSubscriptions.size());
            List<Subscription> batch = activeSubscriptions.subList(start, end);
            for (Subscription subscription : batch) {
                rooms.add(subscription.room());
            }
            rejected.addAll(presence.renew(batch));
        }
        rejected.forEach(this::forget);
        return rooms;
    }

    private void forget(Subscription subscription) {
        local.computeIfPresent(subscription.sessionId(), (ignored, subscriptions) -> {
            subscriptions.remove(subscription.subscriptionId(), subscription);
            return subscriptions.isEmpty() ? null : subscriptions;
        });
    }

    /** Multiple tabs authenticated as the same viewer count as one. */
    public int getOnlineCount(String rid) {
        return presence.count(rid);
    }

    /** Fetches distinct viewer counts for multiple rooms in batches of at most 256 per Redis call. */
    public Map<String, Integer> getOnlineCounts(Collection<String> rooms) {
        if (rooms == null || rooms.isEmpty()) return Map.of();
        List<String> uniqueRooms = List.copyOf(new LinkedHashSet<>(rooms));
        Map<String, Integer> counts = new LinkedHashMap<>(uniqueRooms.size());
        for (int start = 0; start < uniqueRooms.size(); start += COUNT_BATCH_SIZE) {
            int end = Math.min(start + COUNT_BATCH_SIZE, uniqueRooms.size());
            counts.putAll(presence.countBatch(uniqueRooms.subList(start, end)));
        }
        return counts;
    }

    @PreDestroy
    public void close() {
        for (String sid : Set.copyOf(local.keySet())) {
            try {
                handleDisconnect(sid);
            } catch (RuntimeException failure) {
                LOG.warn("Presence shutdown cleanup failed; remaining memberships will expire", failure);
                break;
            }
        }
        local.clear();
    }
}
