package com.eypasoft.euframe.config;

import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 论坛 → 站内通知桥接；论坛模块自身不依赖 message 模块。
 * NotificationService.record 自带 REQUIRES_NEW，这里吞掉全部异常，
 * 通知失败绝不能连累发帖/回帖/审核主流程。
 */
@Component
public class ForumNotificationAdapter implements ForumNotificationPort {
    private static final Logger log = LoggerFactory.getLogger(ForumNotificationAdapter.class);

    private final NotificationService notifications;

    public ForumNotificationAdapter(NotificationService notifications) {
        this.notifications = notifications;
    }

    @Override
    public void publish(ForumNotification notification) {
        try {
            notifications.record(
                    notification.recipientId(),
                    notification.type(),
                    notification.actorId(),
                    "TOPIC",
                    String.valueOf(notification.topicId()),
                    notification.payload(),
                    notification.dedupeKey());
        } catch (RuntimeException failure) {
            log.warn("forum notification {} to user {} failed: {}",
                    notification.type(), notification.recipientId(), failure.getMessage());
        }
    }
}
