package com.eypasoft.euframe.engagement.interaction.application.port.out;

import java.util.List;
import java.util.Map;

/**
 * 文章评论 → 站内通知的出站端口。
 *
 * interaction 模块不依赖 message 模块；桥接实现放在组合根（euframe-server），
 * 与论坛的 ForumNotificationPort 是同一套做法。
 */
public interface CommentNotificationPort {
    /** 通知投递失败不得影响评论主流程，实现方自行吞异常。 */
    void publish(CommentNotification notification);

    /** 批量投递同一评论触发的多条通知，避免 N 次独立事务与查询。 */
    default void publishAll(List<CommentNotification> notifications) {
        if (notifications == null || notifications.isEmpty()) {
            return;
        }
        for (CommentNotification notification : notifications) {
            if (notification != null) {
                publish(notification);
            }
        }
    }

    /**
     * @param recipientId 收件人
     * @param actorId     触发者（评论作者）；审核员删评论这类系统通知为 null，不暴露是哪位审核员
     * @param articleId   评论所属文章，点击通知回到该文章
     * @param payload     展示快照（文章标题、评论摘要、跳转链接等）
     * @param dedupeKey   幂等键；同一 actor 对同一条评论只提醒一次
     */
    record CommentNotification(
            long recipientId,
            String type,
            Long actorId,
            long articleId,
            Map<String, String> payload,
            String dedupeKey
    ) {
        public CommentNotification { payload = Map.copyOf(payload); }
    }
}
