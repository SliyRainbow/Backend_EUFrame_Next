package com.eypasoft.euframe.config;

import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import org.springframework.stereotype.Component;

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
}
