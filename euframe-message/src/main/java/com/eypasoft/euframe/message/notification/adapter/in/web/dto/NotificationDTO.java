package com.eypasoft.euframe.message.notification.adapter.in.web.dto;

import java.time.Instant;
import java.util.Map;

/**
 * 站内通知视图。payload 是产生方写入的展示快照（如 topicTitle/excerpt/reason），
 * 读侧不回查业务模块；actor 昵称/头像在列表组装时批量补齐。
 */
public record NotificationDTO(
        Long id,
        String type,
        Long actorId,
        String actorName,
        String actorAvatar,
        String targetType,
        String targetId,
        Map<String, String> payload,
        boolean read,
        Instant createdAt
) {
    public NotificationDTO { payload = payload == null ? Map.of() : Map.copyOf(payload); }
}
