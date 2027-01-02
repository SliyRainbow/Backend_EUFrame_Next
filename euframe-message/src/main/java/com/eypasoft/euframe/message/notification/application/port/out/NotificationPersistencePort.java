package com.eypasoft.euframe.message.notification.application.port.out;

import com.eypasoft.euframe.message.notification.application.NotificationCategory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Notification facts only; callers own the transaction and recipient authorization. */
public interface NotificationPersistencePort {
    Optional<NotificationRecord> insertIfAbsent(NewNotification notification);

    default List<NotificationRecord> insertAllIfAbsent(List<NewNotification> batch) {
        if (batch == null || batch.isEmpty()) {
            return List.of();
        }
        List<NotificationRecord> inserted = new ArrayList<>(batch.size());
        for (NewNotification notification : batch) {
            if (notification != null) {
                insertIfAbsent(notification).ifPresent(inserted::add);
            }
        }
        return List.copyOf(inserted);
    }

    default List<NotificationRecord> findBefore(long userId, Long cursor, int limit) {
        return findBefore(userId, cursor, limit, NotificationCategory.ALL);
    }

    List<NotificationRecord> findBefore(long userId, Long cursor, int limit, NotificationCategory category);

    default long unreadCount(long userId) {
        return unreadCounts(userId).total();
    }

    UnreadCounts unreadCounts(long userId);

    int markRead(long userId, long notificationId);

    int markAllRead(long userId, NotificationCategory category);

    default NotificationPreferences findPreferences(long userId) {
        return NotificationPreferences.DEFAULT;
    }

    default Map<Long, NotificationPreferences> findPreferencesByUserIds(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, NotificationPreferences> result = new HashMap<>();
        for (Long userId : userIds) {
            if (userId != null) {
                result.putIfAbsent(userId, findPreferences(userId));
            }
        }
        return Map.copyOf(result);
    }

    default NotificationPreferences savePreferences(long userId, NotificationPreferenceUpdate update) {
        return new NotificationPreferences(
                Boolean.TRUE.equals(update.muteReplies()),
                Boolean.TRUE.equals(update.muteMentions()),
                Boolean.TRUE.equals(update.muteLikes()),
                Boolean.TRUE.equals(update.muteSystem()));
    }

    record UnreadCounts(
            long total,
            long systemUnreadCount,
            long interactionsUnreadCount,
            long repliesUnreadCount,
            long mentionsUnreadCount,
            long likesUnreadCount
    ) {
        public UnreadCounts(long total, long systemUnreadCount, long interactionsUnreadCount) {
            this(total, systemUnreadCount, interactionsUnreadCount, 0, 0, 0);
        }
    }

    record NotificationPreferences(
            boolean muteReplies,
            boolean muteMentions,
            boolean muteLikes,
            boolean muteSystem
    ) {
        public static final NotificationPreferences DEFAULT =
                new NotificationPreferences(false, false, false, false);
    }

    record NotificationPreferenceUpdate(
            Boolean muteReplies,
            Boolean muteMentions,
            Boolean muteLikes,
            Boolean muteSystem
    ) {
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
