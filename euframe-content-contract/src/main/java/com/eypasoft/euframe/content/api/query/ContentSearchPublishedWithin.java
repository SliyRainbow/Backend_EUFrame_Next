package com.eypasoft.euframe.content.api.query;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

/**
 * 作品检索发布时间窗口过滤。
 */
public enum ContentSearchPublishedWithin {
    ALL(null),
    DAY(Duration.ofDays(1)),
    WEEK(Duration.ofDays(7)),
    MONTH(Duration.ofDays(30)),
    YEAR(Duration.ofDays(365));

    private final Duration window;

    ContentSearchPublishedWithin(Duration window) {
        this.window = window;
    }

    public Instant cutoff(Instant now) {
        if (window == null) return null;
        return (now == null ? Instant.now() : now).minus(window);
    }

    public static ContentSearchPublishedWithin parseOrDefault(String raw) {
        if (raw == null || raw.isBlank()) {
            return ALL;
        }
        try {
            return ContentSearchPublishedWithin.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(400, "不支持的发布时间范围");
        }
    }
}
