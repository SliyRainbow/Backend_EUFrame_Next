package com.eypasoft.euframe.message.realtime.security;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import java.util.concurrent.ConcurrentHashMap;

/** Local transport identities, removed on disconnect; never a substitute for database authorization. */
@Component
public class RealtimeSessionRegistry {
    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();

    void register(String transportId, Long userId, Long authSessionId, Long tokenVersion) {
        if (transportId != null) sessions.put(transportId, new Session(userId, authSessionId, tokenVersion));
    }

    Session find(String transportId) { return transportId == null ? null : sessions.get(transportId); }

    @EventListener
    public void disconnected(SessionDisconnectEvent event) { sessions.remove(event.getSessionId()); }

    record Session(Long userId, Long authSessionId, Long tokenVersion) { }
}
