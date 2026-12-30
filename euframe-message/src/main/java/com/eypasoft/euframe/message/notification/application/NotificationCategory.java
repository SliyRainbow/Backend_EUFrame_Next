package com.eypasoft.euframe.message.notification.application;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.Locale;

/** Notification inbox category filter backed by actor presence (null = system, non-null = interactions). */
public enum NotificationCategory {
    ALL,
    SYSTEM,
    INTERACTIONS;

    public static NotificationCategory parse(String raw) {
        if (raw == null || raw.isBlank()) return ALL;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "all" -> ALL;
            case "system" -> SYSTEM;
            case "interactions" -> INTERACTIONS;
            default -> throw new BusinessException(400, "不支持的通知分类");
        };
    }
}
