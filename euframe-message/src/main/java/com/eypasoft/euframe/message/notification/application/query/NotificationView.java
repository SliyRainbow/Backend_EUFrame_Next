package com.eypasoft.euframe.message.notification.application.query;

import java.time.Instant;
import java.util.Map;

/** Immutable read projection shared by HTTP and realtime delivery; IDs are exact decimal strings. */
public record NotificationView(
        String id, String type, String actorId, String actorName, String actorAvatar,
        String targetType, String targetId, Map<String, String> payload,
        boolean read, Instant createdAt
) {
    public NotificationView {
        payload = payload == null ? Map.of() : Map.copyOf(payload);
    }
}
