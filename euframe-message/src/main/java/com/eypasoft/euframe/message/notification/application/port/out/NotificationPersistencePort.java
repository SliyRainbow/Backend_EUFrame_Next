package com.eypasoft.euframe.message.notification.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Notification facts only; callers own the transaction and recipient authorization. */
public interface NotificationPersistencePort {
    Optional<NotificationRecord> insertIfAbsent(NewNotification notification);
    List<NotificationRecord> findBefore(long userId, Long cursor, int limit);
    long unreadCount(long userId);
    int markRead(long userId, long notificationId);
    int markAllRead(long userId);

    record NewNotification(
            long userId, String type, Long actorId, String targetType, String targetId,
            Map<String, String> payload, String dedupeKey
    ) {
        public NewNotification {
            targetType = targetType == null ? "" : targetType;
            targetId = targetId == null ? "" : targetId;
            payload = payload == null ? Map.of() : Map.copyOf(payload);
        }
    }

    record NotificationRecord(
            long id, long userId, String type, Long actorId, String targetType, String targetId,
            Map<String, String> payload, boolean read, Instant createdAt
    ) {
        public NotificationRecord {
            payload = payload == null ? Map.of() : Map.copyOf(payload);
        }
    }
}
