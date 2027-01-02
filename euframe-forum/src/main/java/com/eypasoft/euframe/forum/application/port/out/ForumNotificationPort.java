package com.eypasoft.euframe.forum.application.port.out;

import java.util.List;
import java.util.Map;

/**
 * 站内通知出站端口。论坛不依赖 message 模块，由 euframe-server 装配层桥接；
 * 实现方必须自行吞掉异常——通知失败绝不能中断发帖/回帖主流程。
 */
public interface ForumNotificationPort {
    String TYPE_REPLY = "FORUM_REPLY";
    String TYPE_REPLY_CHILD = "FORUM_REPLY_CHILD";
    String TYPE_ACCEPT = "FORUM_ACCEPT";
    String TYPE_TOPIC_APPROVED = "FORUM_TOPIC_APPROVED";
    String TYPE_TOPIC_REJECTED = "FORUM_TOPIC_REJECTED";
    String TYPE_REPLY_LIKE = "FORUM_REPLY_LIKE";
    String TYPE_MENTION = "FORUM_MENTION";
    /** 帖子被加分（只在净分由非正变正时发一次，dedupe 到 topic+actor） */
    String TYPE_TOPIC_SCORED = "FORUM_TOPIC_SCORED";
    /** 帖子被设为精华 */
    String TYPE_TOPIC_FEATURED = "FORUM_TOPIC_FEATURED";
    /** 帖子被移动到别的版块 */
    String TYPE_TOPIC_MOVED = "FORUM_TOPIC_MOVED";
    /** 回复被标为精彩 */
    String TYPE_REPLY_HIGHLIGHTED = "FORUM_REPLY_HIGHLIGHTED";
    /** 版主申请已通过 */
    String TYPE_MODERATOR_APPROVED = "FORUM_MODERATOR_APPROVED";
    /** 版主申请未通过 */
    String TYPE_MODERATOR_REJECTED = "FORUM_MODERATOR_REJECTED";

    void publish(ForumNotification notification);

    /** 批量投递同一次操作触发的多条通知，避免 N 次独立事务与查询。 */
    default void publishAll(List<ForumNotification> notifications) {
        if (notifications == null || notifications.isEmpty()) {
            return;
        }
        for (ForumNotification notification : notifications) {
            if (notification != null) {
                publish(notification);
            }
        }
    }

    /**
     * payload 是展示快照（topicTitle/boardName/excerpt 等），读侧不回查论坛。
     * dedupeKey 非空时同键只落一条——点赞取消再点、编辑帖子重复 @ 同一人都不应刷屏；
     * 回帖/采纳/审核结果传 null（每次都是新事件）。
     */
    record ForumNotification(
            long recipientId,
            String type,
            Long actorId,
            String targetType,
            long topicId,
            Map<String, String> payload,
            String dedupeKey
    ) {
        public ForumNotification {
            targetType = targetType == null || targetType.isBlank() ? "TOPIC" : targetType;
            payload = Map.copyOf(payload);
        }

        public ForumNotification(long recipientId, String type, Long actorId, long topicId,
                                 Map<String, String> payload, String dedupeKey) {
            this(recipientId, type, actorId, "TOPIC", topicId, payload, dedupeKey);
        }

        /** 不去重的通知（回帖/采纳/审核结果）。 */
        public ForumNotification(long recipientId, String type, Long actorId, long topicId,
                                 Map<String, String> payload) {
            this(recipientId, type, actorId, "TOPIC", topicId, payload, null);
        }
    }
}
