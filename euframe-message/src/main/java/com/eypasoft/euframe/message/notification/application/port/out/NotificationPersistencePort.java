package com.eypasoft.euframe.message.notification.application.port.out;

import com.eypasoft.euframe.message.notification.application.NotificationCategory;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Notification facts only; callers own the transaction and recipient authorization. */
public interface NotificationPersistencePort {
    Optional<NotificationRecord> insertIfAbsent(NewNotification notification);

    default List<NotificationRecord> findBefore(long userId, Long cursor, int limit) {
        return findBefore(userId, cursor, limit, NotificationCategory.ALL);
    }

    List<NotificationRecord> findBefore(long userId, Long cursor, int limit, NotificationCategory category);

    default long unreadCount(long userId) {
        return unreadCounts(userId).total();
    }

    UnreadCounts unreadCounts(long userId);

    int markRead(long userId, long notificationId);

    default int markAllRead(long userId) {
        return markAllRead(userId, NotificationCategory.ALL);
    }

    int markAllRead(long userId, NotificationCategory category);

    record UnreadCounts(long total, long systemUnreadCount, long interactionsUnreadCount) {
    }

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
