package com.eypasoft.euframe.message.realtime;

import org.springframework.messaging.simp.broker.BrokerAvailabilityEvent;
import java.util.concurrent.ConcurrentHashMap;
import com.eypasoft.euframe.message.realtime.application.SocketStatsService;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;
import org.springframework.web.socket.messaging.SessionUnsubscribeEvent;

import java.security.Principal;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bridges STOMP lifecycle events to the Redis-backed "watching now" counter. */
@Component
public class VideoEpisodeWatchStatsListener {
    private static final Pattern STATS_TOPIC = Pattern.compile("^/topic/video-episode\\.stats\\.(\\d+)$");
    private static final String ROOM_PREFIX = "episode:";

    private final Map<String, Integer> lastBroadcast = new ConcurrentHashMap<>();
    private final SocketStatsService stats;
    private final SimpMessagingTemplate messaging;

    public VideoEpisodeWatchStatsListener(SocketStatsService stats, SimpMessagingTemplate messaging) {
        this.stats = stats;
        this.messaging = messaging;
    }

    @EventListener
    public void onSubscribe(SessionSubscribeEvent event) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(event.getMessage(), StompHeaderAccessor.class);
        if (accessor == null) return;
        Matcher topic = STATS_TOPIC.matcher(accessor.getDestination() == null ? "" : accessor.getDestination());
        if (!topic.matches()) return;

        String sessionId = accessor.getSessionId();
        String subscriptionId = accessor.getSubscriptionId();
        String viewerId = viewerId(accessor);
        if (sessionId == null || subscriptionId == null || viewerId == null) return;

        String room = ROOM_PREFIX + topic.group(1);
        stats.handleJoin(room, sessionId, subscriptionId, viewerId);
        publish(room, true);
    }

    @EventListener
    public void onUnsubscribe(SessionUnsubscribeEvent event) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(event.getMessage(), StompHeaderAccessor.class);
        if (accessor == null || accessor.getSessionId() == null || accessor.getSubscriptionId() == null) return;
        String room = stats.handleLeave(accessor.getSessionId(), accessor.getSubscriptionId());
        if (room != null) publish(room, true);
    }

    @EventListener
    public void onDisconnect(SessionDisconnectEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        String sessionId = accessor.getSessionId();
        if (sessionId == null) return;
        Set<String> rooms = stats.handleDisconnect(sessionId);
        rooms.forEach(room -> publish(room, true));
    }

    private String viewerId(StompHeaderAccessor accessor) {
        Principal principal = accessor.getUser();
        if (principal != null && principal.getName() != null && !principal.getName().isBlank()) {
            return "user:" + principal.getName();
        }
        Map<String, Object> attributes = accessor.getSessionAttributes();
        Object deviceId = attributes == null ? null : attributes.get("device-id");
        return deviceId instanceof String value && !value.isBlank() ? "device:" + value : null;
    }

    /** Refresh live leases and broadcast expiry corrections to rooms with local subscribers. */
    @Scheduled(fixedDelayString = "${app.websocket.presence-renew-ms:15000}")
    public void refreshPresence() {
        var rooms = stats.renewLeases();
        lastBroadcast.keySet().retainAll(rooms);
        rooms.forEach(room -> publish(room, false));
    }

    @EventListener
    public void brokerAvailabilityChanged(BrokerAvailabilityEvent event) {
        lastBroadcast.clear();
    }

    private void publish(String room, boolean membershipChanged) {
        if (!room.startsWith(ROOM_PREFIX)) return;
        String episodeId = room.substring(ROOM_PREFIX.length());
        lastBroadcast.compute(room, (key, previous) -> {
            int count = stats.getOnlineCount(key);
            if (membershipChanged || previous == null || previous != count) {
                messaging.convertAndSend("/topic/video-episode.stats." + episodeId, Map.of("watching", count));
            }
            return count == 0 ? null : count;
        });
    }
}
