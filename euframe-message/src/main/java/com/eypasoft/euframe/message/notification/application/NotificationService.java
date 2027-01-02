package com.eypasoft.euframe.message.notification.application;

import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationEventPort;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NewNotification;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NotificationPreferenceUpdate;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NotificationPreferences;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NotificationRecord;
import com.eypasoft.euframe.message.notification.application.query.NotificationPageView;
import com.eypasoft.euframe.message.notification.application.query.NotificationPreferenceView;
import com.eypasoft.euframe.message.notification.application.query.NotificationUnreadCountView;
import com.eypasoft.euframe.message.notification.application.query.NotificationView;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.api.UserBlockDirectory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Record the notification and its delivery work together in an independent transaction.
 * Business bridges invoke this after their main commit; failure does not roll back that main work.
 */
@Service
public class NotificationService {
    private static final Set<String> BLOCK_SUPPRESSED_TYPES = Set.of(
            "ARTICLE_COMMENT",
            "ARTICLE_COMMENT_REPLY",
            "ARTICLE_COMMENT_MENTION",
            "ARTICLE_LIKE",
            "ARTICLE_COMMENT_LIKE",
            "FORUM_REPLY",
            "FORUM_REPLY_CHILD",
            "FORUM_MENTION",
            "FORUM_REPLY_LIKE"
    );

    private static final List<String> CRITICAL_TYPE_PREFIXES = List.of(
            "MODERATION_",
            "SANCTION_",
            "ORDER_",
            "AFTER_SALE_",
            "MERCHANT_",
            "REFUND_",
            "PAYMENT_",
            "SECURITY_",
            "ACCOUNT_"
    );

    private static final Set<String> CRITICAL_EXACT_TYPES = Set.of(
            "COMMENT_DELETED",
            "CONTENT_TAKEN_DOWN",
            "CONTENT_DELETED",
            "CONTENT_REJECTED",
            "CONTENT_REVISION_REJECTED",
            "FORUM_TOPIC_REJECTED"
    );

    private final NotificationPersistencePort persistence;
    private final NotificationEventPort events;
    private final IdentityAccountDirectory accounts;
    private final UserBlockDirectory userBlocks;

    public NotificationService(NotificationPersistencePort persistence, NotificationEventPort events,
                               IdentityAccountDirectory accounts) {
        this(persistence, events, accounts, UserBlockDirectory.NONE);
    }

    @Autowired
    public NotificationService(NotificationPersistencePort persistence, NotificationEventPort events,
                               IdentityAccountDirectory accounts, UserBlockDirectory userBlocks) {
        this.persistence = persistence;
        this.events = events;
        this.accounts = accounts;
        this.userBlocks = userBlocks == null ? UserBlockDirectory.NONE : userBlocks;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(long userId, String type, Long actorId, String targetType, String targetId,
                       Map<String, String> payload) {
        record(userId, type, actorId, targetType, targetId, payload, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(long userId, String type, Long actorId, String targetType, String targetId,
                       Map<String, String> payload, String dedupeKey) {
        if (shouldSuppressForBlock(userId, type, actorId) || shouldSuppressForPreference(userId, type, actorId)) {
            return;
        }
        var inserted = persistence.insertIfAbsent(
                new NewNotification(userId, type, actorId, targetType, targetId, payload, dedupeKey));
        if (inserted.isEmpty()) return;
        var row = inserted.get();
        events.enqueueCreated(userId, toView(row, resolveActors(List.of(row))));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordBatch(List<NewNotification> batch) {
        if (batch == null || batch.isEmpty()) {
            return;
        }
        List<NewNotification> candidates = batch.stream().filter(Objects::nonNull).toList();
        if (candidates.isEmpty()) {
            return;
        }

        // 1. Batch block checks grouped by actorId.
        Map<Long, Set<Long>> blockCandidatesByActor = new LinkedHashMap<>();
        for (NewNotification notification : candidates) {
            if (isBlockCheckRequired(notification.userId(), notification.type(), notification.actorId())) {
                blockCandidatesByActor
                        .computeIfAbsent(notification.actorId(), ignored -> new LinkedHashSet<>())
                        .add(notification.userId());
            }
        }
        Map<Long, Set<Long>> blockersByActor = new HashMap<>(blockCandidatesByActor.size());
        for (Map.Entry<Long, Set<Long>> entry : blockCandidatesByActor.entrySet()) {
            blockersByActor.put(entry.getKey(), userBlocks.blockerIdsOf(entry.getValue(), entry.getKey()));
        }

        List<NewNotification> afterBlockFilter = new ArrayList<>(candidates.size());
        for (NewNotification notification : candidates) {
            if (isBlockCheckRequired(notification.userId(), notification.type(), notification.actorId())
                    && blockersByActor.getOrDefault(notification.actorId(), Set.of()).contains(notification.userId())) {
                continue;
            }
            afterBlockFilter.add(notification);
        }
        if (afterBlockFilter.isEmpty()) {
            return;
        }

        // 2. Batch preference lookup for recipients with preference-governed notification types.
        Set<Long> preferenceUserIds = new LinkedHashSet<>();
        for (NewNotification notification : afterBlockFilter) {
            if (requiresPreferenceCheck(notification.type(), notification.actorId())) {
                preferenceUserIds.add(notification.userId());
            }
        }
        Map<Long, NotificationPreferences> preferencesByUser = preferenceUserIds.isEmpty()
                ? Map.of()
                : persistence.findPreferencesByUserIds(preferenceUserIds);

        List<NewNotification> deliverable = new ArrayList<>(afterBlockFilter.size());
        for (NewNotification notification : afterBlockFilter) {
            if (isSuppressedByPreference(
                    notification.type(),
                    notification.actorId(),
                    preferencesByUser.get(notification.userId()))) {
                continue;
            }
            deliverable.add(notification);
        }
        if (deliverable.isEmpty()) {
            return;
        }

        // 3. Single batch insert with dedupe.
        List<NotificationRecord> inserted = persistence.insertAllIfAbsent(deliverable);
        if (inserted.isEmpty()) {
            return;
        }

        // 4. Single actor lookup and batch outbox enqueue.
        Map<Long, IdentityAccountView> actors = resolveActors(inserted);
        List<NotificationEventPort.CreatedNotification> createdEvents = new ArrayList<>(inserted.size());
        for (NotificationRecord row : inserted) {
            createdEvents.add(new NotificationEventPort.CreatedNotification(row.userId(), toView(row, actors)));
        }
        events.enqueueCreatedBatch(createdEvents);
    }

    private boolean isBlockCheckRequired(long recipientId, String type, Long actorId) {
        if (actorId == null || actorId <= 0 || actorId == recipientId) {
            return false;
        }
        return type != null && BLOCK_SUPPRESSED_TYPES.contains(type);
    }

    private boolean shouldSuppressForBlock(long recipientId, String type, Long actorId) {
        if (!isBlockCheckRequired(recipientId, type, actorId)) {
            return false;
        }
        return userBlocks.isBlocked(recipientId, actorId);
    }

    private static boolean requiresPreferenceCheck(String type, Long actorId) {
        if (type == null || type.isBlank() || isCriticalNotificationType(type)) {
            return false;
        }
        boolean isReply = NotificationCategory.REPLY_TYPES.contains(type);
        boolean isMention = NotificationCategory.MENTION_TYPES.contains(type);
        boolean isLike = NotificationCategory.LIKE_TYPES.contains(type);
        boolean isNonCriticalSystem = !isReply && !isMention && !isLike && actorId == null;
        return isReply || isMention || isLike || isNonCriticalSystem;
    }

    private static boolean isSuppressedByPreference(String type, Long actorId, NotificationPreferences preferences) {
        if (preferences == null || !requiresPreferenceCheck(type, actorId)) {
            return false;
        }
        if (NotificationCategory.REPLY_TYPES.contains(type)) return preferences.muteReplies();
        if (NotificationCategory.MENTION_TYPES.contains(type)) return preferences.muteMentions();
        if (NotificationCategory.LIKE_TYPES.contains(type)) return preferences.muteLikes();
        return preferences.muteSystem();
    }

    private boolean shouldSuppressForPreference(long recipientId, String type, Long actorId) {
        if (!requiresPreferenceCheck(type, actorId)) {
            return false;
        }
        return isSuppressedByPreference(type, actorId, persistence.findPreferences(recipientId));
    }

    private static boolean isCriticalNotificationType(String type) {
        if (CRITICAL_EXACT_TYPES.contains(type)) {
            return true;
        }
        for (String prefix : CRITICAL_TYPE_PREFIXES) {
            if (type.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    @Transactional(readOnly = true)
    public NotificationPageView list(long userId, Long cursor, int size) {
        return list(userId, cursor, size, NotificationCategory.ALL);
    }

    @Transactional(readOnly = true)
    public NotificationPageView list(long userId, Long cursor, int size, NotificationCategory category) {
        int limit = PageSizePolicy.PUBLIC.resolve(size);
        NotificationCategory resolved = category == null ? NotificationCategory.ALL : category;
        List<NotificationRecord> rows = persistence.findBefore(userId, cursor, limit + 1, resolved);
        boolean hasMore = rows.size() > limit;
        List<NotificationRecord> page = hasMore ? rows.subList(0, limit) : rows;
        String nextCursor = hasMore && !page.isEmpty() ? Long.toString(page.getLast().id()) : null;
        Map<Long, IdentityAccountView> actors = resolveActors(page);
        var counts = persistence.unreadCounts(userId);
        return new NotificationPageView(page.stream().map(row -> toView(row, actors)).toList(),
                nextCursor, hasMore, counts.total(), counts.systemUnreadCount(), counts.interactionsUnreadCount(),
                counts.repliesUnreadCount(), counts.mentionsUnreadCount(), counts.likesUnreadCount());
    }

    @Transactional(readOnly = true)
    public long unreadCount(long userId) {
        return persistence.unreadCount(userId);
    }

    @Transactional(readOnly = true)
    public NotificationUnreadCountView unreadCounts(long userId) {
        var counts = persistence.unreadCounts(userId);
        return new NotificationUnreadCountView(
                counts.total(),
                counts.systemUnreadCount(),
                counts.interactionsUnreadCount(),
                counts.repliesUnreadCount(),
                counts.mentionsUnreadCount(),
                counts.likesUnreadCount());
    }

    @Transactional(readOnly = true)
    public NotificationPreferenceView getPreferences(long userId) {
        NotificationPreferences preferences = persistence.findPreferences(userId);
        return toPreferenceView(preferences);
    }

    @Transactional
    public NotificationPreferenceView updatePreferences(
            long userId,
            Boolean muteReplies,
            Boolean muteMentions,
            Boolean muteLikes,
            Boolean muteSystem
    ) {
        NotificationPreferences saved = persistence.savePreferences(
                userId,
                new NotificationPreferenceUpdate(muteReplies, muteMentions, muteLikes, muteSystem));
        return toPreferenceView(saved);
    }

    private static NotificationPreferenceView toPreferenceView(NotificationPreferences preferences) {
        if (preferences == null) {
            return NotificationPreferenceView.DEFAULT;
        }
        return new NotificationPreferenceView(
                preferences.muteReplies(),
                preferences.muteMentions(),
                preferences.muteLikes(),
                preferences.muteSystem());
    }

    @Transactional
    public int markRead(long userId, long notificationId) {
        return persistence.markRead(userId, notificationId);
    }

    @Transactional
    public int markAllRead(long userId) {
        return markAllRead(userId, NotificationCategory.ALL);
    }

    @Transactional
    public int markAllRead(long userId, NotificationCategory category) {
        return persistence.markAllRead(userId, category == null ? NotificationCategory.ALL : category);
    }

    private Map<Long, IdentityAccountView> resolveActors(List<NotificationRecord> rows) {
        var ids = rows.stream().map(NotificationRecord::actorId).filter(Objects::nonNull).collect(Collectors.toSet());
        return ids.isEmpty() ? Map.of() : accounts.findByIds(ids);
    }

    private NotificationView toView(NotificationRecord row, Map<Long, IdentityAccountView> actors) {
        IdentityAccountView actor = row.actorId() == null ? null : actors.get(row.actorId());
        return new NotificationView(
                Long.toString(row.id()), row.type(), row.actorId() == null ? null : Long.toString(row.actorId()),
                actor == null ? null : actor.displayName(), actor == null ? null : actor.avatar(),
                row.targetType(), row.targetId(), row.payload(), row.read(), row.createdAt());
    }
}
