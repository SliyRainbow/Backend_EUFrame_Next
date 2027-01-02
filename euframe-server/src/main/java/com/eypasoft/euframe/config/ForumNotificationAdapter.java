package com.eypasoft.euframe.config;

import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NewNotification;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * 论坛 → 站内通知桥接；论坛模块自身不依赖 message 模块。
 * 主事务提交后独立记录；通知失败不影响发帖/回帖/审核主流程。
 */
@Component
public class ForumNotificationAdapter implements ForumNotificationPort {
    private final NotificationService notifications;
    private final AfterCommitSideEffects sideEffects;

    public ForumNotificationAdapter(NotificationService notifications, AfterCommitSideEffects sideEffects) {
        this.notifications = notifications;
        this.sideEffects = sideEffects;
    }

    @Override
    public void publish(ForumNotification notification) {
        sideEffects.run("forum-notification", () -> record(notification));
    }

    @Override
    public void publishAll(List<ForumNotification> batch) {
        if (batch == null || batch.isEmpty()) {
            return;
        }
        List<NewNotification> records = batch.stream()
                .filter(Objects::nonNull)
                .map(ForumNotificationAdapter::toNewNotification)
                .toList();
        if (records.isEmpty()) {
            return;
        }
        sideEffects.run("forum-notification-batch", () -> notifications.recordBatch(records));
    }

    private void record(ForumNotification notification) {
        notifications.record(
                notification.recipientId(),
                notification.type(),
                notification.actorId(),
                notification.targetType(),
                String.valueOf(notification.topicId()),
                notification.payload(),
                notification.dedupeKey());
    }

    private static NewNotification toNewNotification(ForumNotification notification) {
        return new NewNotification(
                notification.recipientId(),
                notification.type(),
                notification.actorId(),
                notification.targetType(),
                String.valueOf(notification.topicId()),
                notification.payload(),
                notification.dedupeKey());
    }
}
