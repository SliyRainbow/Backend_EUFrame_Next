package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort.ForumNotification;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 发帖与回帖共用的 @ 提及通知派发。 */
@Component
class ForumMentionNotifier {
    private final ForumAuthorDirectoryPort authors;
    private final ForumNotificationPort notifications;

    ForumMentionNotifier(ForumAuthorDirectoryPort authors, ForumNotificationPort notifications) {
        this.authors = authors;
        this.notifications = notifications;
    }

    /**
     * 给正文里 @ 到的人发通知。
     *
     * @param sourceKey     去重维度，帖子传 {@code "TOPIC:{id}"}、回复传 {@code "REPLY:{id}"}；
     *                      同一条内容重复 @ 同一人只提醒一次
     * @param alreadyNotified 本次已由其它规则通知过的人（如楼层作者），不再重复打扰
     */
    void notifyMentions(String sanitizedHtml, long actorId, long topicId, String sourceKey,
                        Map<String, String> payload, Set<Long> alreadyNotified) {
        List<ForumNotification> pending = buildMentionNotifications(
                sanitizedHtml, actorId, topicId, sourceKey, payload, alreadyNotified);
        if (!pending.isEmpty()) {
            notifications.publishAll(pending);
        }
    }

    List<ForumNotification> buildMentionNotifications(String sanitizedHtml, long actorId, long topicId, String sourceKey,
                                                      Map<String, String> payload, Set<Long> alreadyNotified) {
        Set<Long> candidates = ForumMentionParser.extractUserIds(sanitizedHtml);
        if (candidates.isEmpty()) return List.of();

        // 回查用户目录：@ 到的 id 可能已注销或本就是伪造的，只给真实存在的人发
        Set<Long> existing = authors.findByIds(candidates).keySet();
        List<ForumNotification> pending = new ArrayList<>();
        for (Long userId : candidates) {
            if (userId == actorId || !existing.contains(userId)
                    || (alreadyNotified != null && alreadyNotified.contains(userId))) {
                continue;
            }
            pending.add(new ForumNotification(
                    userId, ForumNotificationPort.TYPE_MENTION, actorId, topicId, payload,
                    ForumNotificationPort.TYPE_MENTION + ":" + sourceKey + ":" + userId));
        }
        return pending;
    }
}
