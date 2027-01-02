package com.eypasoft.euframe.config;

import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentNotificationPort;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NewNotification;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * 文章评论 → 站内通知桥接；interaction 模块自身不依赖 message 模块。
 * 与 {@link ForumNotificationAdapter} 同一套写法：NotificationService.record 自带 REQUIRES_NEW，
 * 主事务提交后尽力执行，通知失败不影响评论主流程。
 *
 * targetType 用 ARTICLE、targetId 用文章 id；具体跳哪个路由由前端按 payload.articleType 决定
 * （作品详情页按类型分路由，路由表属于前端，不该在后端复制一份）。
 */
@Component
public class CommentNotificationAdapter implements CommentNotificationPort {
    private final NotificationService notifications;
    private final AfterCommitSideEffects sideEffects;

    public CommentNotificationAdapter(NotificationService notifications, AfterCommitSideEffects sideEffects) {
        this.notifications = notifications;
        this.sideEffects = sideEffects;
    }

    @Override
    public void publish(CommentNotification notification) {
        sideEffects.run("comment-notification", () -> record(notification));
    }

    @Override
    public void publishAll(List<CommentNotification> batch) {
        if (batch == null || batch.isEmpty()) {
            return;
        }
        List<NewNotification> records = batch.stream()
                .filter(Objects::nonNull)
                .map(CommentNotificationAdapter::toNewNotification)
                .toList();
        if (records.isEmpty()) {
            return;
        }
        sideEffects.run("comment-notification-batch", () -> notifications.recordBatch(records));
    }

    private void record(CommentNotification notification) {
        notifications.record(
                notification.recipientId(),
                notification.type(),
                notification.actorId(),
                "ARTICLE",
                String.valueOf(notification.articleId()),
                notification.payload(),
                notification.dedupeKey());
    }

    private static NewNotification toNewNotification(CommentNotification notification) {
        return new NewNotification(
                notification.recipientId(),
                notification.type(),
                notification.actorId(),
                "ARTICLE",
                String.valueOf(notification.articleId()),
                notification.payload(),
                notification.dedupeKey());
    }
}
