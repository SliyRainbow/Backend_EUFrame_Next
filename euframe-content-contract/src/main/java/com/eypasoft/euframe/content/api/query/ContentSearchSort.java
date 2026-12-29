package com.eypasoft.euframe.content.api.query;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.Locale;

/**
 * 作品检索排序口径。
 */
public enum ContentSearchSort {
    /** 相关性优先（无关键词时等价于最新发布）。 */
    RELEVANCE,
    /** 最新发布时间倒序。 */
    NEWEST,
    /** 热度（点赞数）倒序，同赞按最新发布时间倒序。 */
    POPULAR;

    public static ContentSearchSort parseOrDefault(String raw, boolean hasKeyword) {
        if (raw == null || raw.isBlank()) {
            return hasKeyword ? RELEVANCE : NEWEST;
        }
        try {
            return ContentSearchSort.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(400, "不支持的排序方式");
        }
    }
}
