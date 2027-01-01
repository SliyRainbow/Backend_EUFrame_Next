package com.eypasoft.euframe.content.api.model;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.Locale;

public enum ArticleType {
    VIDEO, MUSIC, LITERATURE, GALLERY, GAME;

    /**
     * 解析可选的内容类型筛选参数。
     * 空值、空白或大小写不敏感的 {@code "ALL"} 返回 {@code null}，其余非法值抛出 400 {@link BusinessException}。
     */
    public static ArticleType parseOptionalFilter(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if ("ALL".equals(normalized)) return null;
        try {
            return ArticleType.valueOf(normalized);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(400, "不支持的内容类型");
        }
    }
}
