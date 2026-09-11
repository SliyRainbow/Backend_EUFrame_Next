package com.eypasoft.euframe.config;

import com.eypasoft.euframe.interaction.application.port.out.CommentNotificationPort;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 文章评论 → 站内通知桥接；interaction 模块自身不依赖 message 模块。
 * 与 {@link ForumNotificationAdapter} 同一套写法：NotificationService.record 自带 REQUIRES_NEW，
 * 这里吞掉全部异常，通知失败绝不能连累发评论主流程。
 *
 * targetType 用 ARTICLE、targetId 用文章 id；具体跳哪个路由由前端按 payload.articleType 决定
 * （作品详情页按类型分路由，路由表属于前端，不该在后端复制一份）。
 */
@Component
public class CommentNotificationAdapter implements CommentNotificationPort {
    private static final Logger log = LoggerFactory.getLogger(CommentNotificationAdapter.class);

    private final NotificationService notifications;

    public CommentNotificationAdapter(NotificationService notifications) {
        this.notifications = notifications;
    }

    @Override
    public void publish(CommentNotification notification) {
        try {
            notifications.record(
                    notification.recipientId(),
                    notification.type(),
                    notification.actorId(),
                    "ARTICLE",
                    String.valueOf(notification.articleId()),
                    notification.payload(),
                    notification.dedupeKey());
        } catch (RuntimeException failure) {
            log.warn("comment notification {} to user {} failed: {}",
                    notification.type(), notification.recipientId(), failure.getMessage());
        }
    }
}
