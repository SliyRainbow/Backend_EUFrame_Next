package com.eypasoft.euframe.message.realtime.application;

import com.eypasoft.euframe.message.realtime.application.port.out.SocketPresencePort;
import com.eypasoft.euframe.message.realtime.application.port.out.SocketPresencePort.Subscription;
import com.eypasoft.euframe.message.realtime.application.port.out.SocketConnectionPort;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;

/**
 * Counts distinct viewers across subscriptions and nodes. Each node renews only its own
 * live subscriptions; lost disconnect events or node failure stop contributing after the lease.
 * Redis failures propagate to reads. Renewals retry on the next tick.
 */
@Service
public class SocketStatsService {
    private static final Logger LOG = LoggerFactory.getLogger(SocketStatsService.class);
    private static final int RENEW_BATCH_SIZE = 256;
    private final SocketPresencePort presence;
    private final SocketConnectionPort connections;
    private final Map<String, Map<String, Subscription>> local = new HashMap<>();

    public SocketStatsService(SocketPresencePort presence, SocketConnectionPort connections) {
        this.presence = presence;
        this.connections = connections;
    }

    /** Duplicate events replace the same membership, never another subscription. */
    public synchronized void handleJoin(String rid, String sid, String subId, String uid) {
        if (!connections.isOpen(sid)) return;
        Subscription subscription = new Subscription(rid, sid, subId, uid);
        local.computeIfAbsent(sid, ignored -> new HashMap<>()).put(subId, subscription);
        // Retain the live transport on an infrastructure failure so renewal can restore lost cache data.
        if (!presence.join(subscription)) forget(subscription);
    }

    public synchronized String handleLeave(String sid, String subId) {
        Map<String, Subscription> subscriptions = local.get(sid);
        Subscription known = null;
        if (subscriptions != null) {
            known = subscriptions.remove(subId);
            if (subscriptions.isEmpty()) local.remove(sid);
        }
        return presence.leave(sid, subId, known);
    }

    public synchronized Set<String> handleDisconnect(String sid) {
        Map<String, Subscription> known = local.remove(sid);
        return presence.disconnect(sid, known == null ? List.of() : known.values());
    }

    /** Each Redis command renews at most 256 subscriptions, drawn only from active local sockets. */
    public synchronized Set<String> renewLeases() {
        Set<String> rooms = new HashSet<>();
        for (String sid : new HashSet<>(local.keySet())) {
            if (!connections.isOpen(sid)) rooms.addAll(handleDisconnect(sid));
        }
        var batch = new ArrayList<Subscription>(RENEW_BATCH_SIZE);
        var rejected = new ArrayList<Subscription>();
        for (Map<String, Subscription> subscriptions : local.values()) {
            for (Subscription subscription : subscriptions.values()) {
                rooms.add(subscription.room());
                batch.add(subscription);
                if (batch.size() == RENEW_BATCH_SIZE) {
                    rejected.addAll(presence.renew(batch));
                    batch.clear();
                }
            }
        }
        if (!batch.isEmpty()) rejected.addAll(presence.renew(batch));
        rejected.forEach(this::forget);
        return rooms;
    }

    private void forget(Subscription subscription) {
        Map<String, Subscription> subscriptions = local.get(subscription.sessionId());
        if (subscriptions == null) return;
        subscriptions.remove(subscription.subscriptionId(), subscription);
        if (subscriptions.isEmpty()) local.remove(subscription.sessionId());
    }

    /** Multiple tabs authenticated as the same viewer count as one. */
    public int getOnlineCount(String rid) {
        return presence.count(rid);
    }

    public synchronized void forcePurgeRoom(String rid) {
        local.values().forEach(subscriptions -> subscriptions.values().removeIf(subscription -> subscription.room().equals(rid)));
        local.values().removeIf(Map::isEmpty);
        presence.purge(rid);
    }

    @PreDestroy
    public synchronized void close() {
        for (String sid : new HashSet<>(local.keySet())) {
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
