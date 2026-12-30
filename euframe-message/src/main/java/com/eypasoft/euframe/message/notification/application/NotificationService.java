package com.eypasoft.euframe.message.notification.application;

import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationEventPort;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NewNotification;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NotificationRecord;
import com.eypasoft.euframe.message.notification.application.query.NotificationPageView;
import com.eypasoft.euframe.message.notification.application.query.NotificationUnreadCountView;
import com.eypasoft.euframe.message.notification.application.query.NotificationView;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Record the notification and its delivery work together in an independent transaction.
 * Business bridges invoke this after their main commit; failure does not roll back that main work.
 */
@Service
public class NotificationService {
    private final NotificationPersistencePort persistence;
    private final NotificationEventPort events;
    private final IdentityAccountDirectory accounts;

    public NotificationService(NotificationPersistencePort persistence, NotificationEventPort events,
                               IdentityAccountDirectory accounts) {
        this.persistence = persistence;
        this.events = events;
        this.accounts = accounts;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(long userId, String type, Long actorId, String targetType, String targetId,
                       Map<String, String> payload) {
        record(userId, type, actorId, targetType, targetId, payload, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(long userId, String type, Long actorId, String targetType, String targetId,
                       Map<String, String> payload, String dedupeKey) {
        var inserted = persistence.insertIfAbsent(
                new NewNotification(userId, type, actorId, targetType, targetId, payload, dedupeKey));
        if (inserted.isEmpty()) return;
        var row = inserted.get();
        events.enqueueCreated(userId, toView(row, resolveActors(List.of(row))));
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
                nextCursor, hasMore, counts.total(), counts.systemUnreadCount(), counts.interactionsUnreadCount());
    }

    @Transactional(readOnly = true)
    public long unreadCount(long userId) {
        return persistence.unreadCount(userId);
    }

    @Transactional(readOnly = true)
    public NotificationUnreadCountView unreadCounts(long userId) {
        var counts = persistence.unreadCounts(userId);
        return new NotificationUnreadCountView(counts.total(), counts.systemUnreadCount(), counts.interactionsUnreadCount());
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
