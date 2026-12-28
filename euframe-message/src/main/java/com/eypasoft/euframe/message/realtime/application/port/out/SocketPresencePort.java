package com.eypasoft.euframe.message.realtime.application.port.out;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Atomic subscription membership with renewable leases and distinct-viewer counts. */
public interface SocketPresencePort {
    record Subscription(String room, String sessionId, String subscriptionId, String viewerId) { }

    boolean join(Subscription subscription);

    String leave(String sessionId, String subscriptionId, Subscription known);

    Set<String> disconnect(String sessionId, Collection<Subscription> known);

    /** Returns memberships explicitly removed by a disconnect or purge. Missing cache data is rebuilt. */
    Collection<Subscription> renew(Collection<Subscription> subscriptions);

    int count(String room);

    default Map<String, Integer> countBatch(Collection<String> rooms) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String room : rooms) {
            counts.put(room, count(room));
        }
        return counts;
    }

    void purge(String room);
}
