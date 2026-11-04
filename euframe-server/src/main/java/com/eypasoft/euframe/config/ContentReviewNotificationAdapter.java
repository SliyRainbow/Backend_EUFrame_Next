package com.eypasoft.euframe.config;

import com.eypasoft.euframe.content.application.port.out.ContentReviewNotificationPort;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 作品审核结论 → 作者的站内通知；content 模块自身不依赖 message 模块。
 * 与评论、论坛通知同一套写法：主事务提交后独立记录，通知失败不影响审核。
 *
 * <p>通知类型是 {@code CONTENT_} 加结论（如 CONTENT_TAKEN_DOWN），以系统身份发出（没有触发者），
 * 不暴露是哪位审核员处理的。targetType 用 ARTICLE、targetId 用作品 id；跳转到作品页还是创作中心由前端按类型决定。</p>
 */
@Component
public class ContentReviewNotificationAdapter implements ContentReviewNotificationPort {
    private final NotificationService notifications;
    private final AfterCommitSideEffects sideEffects;

    public ContentReviewNotificationAdapter(NotificationService notifications, AfterCommitSideEffects sideEffects) {
        this.notifications = notifications;
        this.sideEffects = sideEffects;
    }

    @Override
    public void publish(ReviewNotice notice) {
        sideEffects.run("content-review-notification", () -> record(notice));
    }

    private void record(ReviewNotice notice) {
        Map<String, String> payload = new HashMap<>();
        payload.put("title", notice.title());
        payload.put("articleType", notice.articleType().name());
        if (notice.reason() != null) payload.put("reason", notice.reason());
        notifications.record(
                notice.authorId(),
                "CONTENT_" + notice.outcome().name(),
                null,
                "ARTICLE",
                String.valueOf(notice.articleId()),
                payload);
    }
}
