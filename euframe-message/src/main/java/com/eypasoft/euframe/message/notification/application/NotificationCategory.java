package com.eypasoft.euframe.message.notification.application;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.Locale;
import java.util.Set;

/** Notification inbox category filter supporting top-level tabs and interaction sub-categories. */
public enum NotificationCategory {
    ALL,
    SYSTEM,
    INTERACTIONS,
    REPLIES,
    MENTIONS,
    LIKES;

    public static final Set<String> REPLY_TYPES = Set.of(
            "FORUM_REPLY",
            "FORUM_REPLY_CHILD",
            "ARTICLE_COMMENT",
            "ARTICLE_COMMENT_REPLY"
    );

    public static final Set<String> MENTION_TYPES = Set.of(
            "FORUM_MENTION",
            "ARTICLE_COMMENT_MENTION"
    );

    public static final Set<String> LIKE_TYPES = Set.of(
            "FORUM_REPLY_LIKE",
            "ARTICLE_LIKE",
            "ARTICLE_COMMENT_LIKE"
    );

    public static NotificationCategory parse(String raw) {
        if (raw == null || raw.isBlank()) return ALL;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "all" -> ALL;
            case "system" -> SYSTEM;
            case "interactions" -> INTERACTIONS;
            case "replies" -> REPLIES;
            case "mentions" -> MENTIONS;
            case "likes" -> LIKES;
            default -> throw new BusinessException(400, "不支持的通知分类");
        };
    }
}
