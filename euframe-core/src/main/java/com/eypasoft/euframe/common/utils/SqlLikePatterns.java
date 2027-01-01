package com.eypasoft.euframe.common.utils;

import java.util.Locale;

/**
 * SQL {@code LIKE} / {@code ILIKE} 通配符转义工具（统一搭配 {@code ESCAPE '\'} 使用）。
 */
public final class SqlLikePatterns {
    private SqlLikePatterns() {
    }

    /**
     * 将用户输入中的 {@code \}、{@code %}、{@code _} 转义为普通字面字符。
     */
    public static String escape(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * 将用户输入裁剪空白、按 {@link Locale#ROOT} 转小写、转义通配符并在两侧包裹 {@code %}，
     * 供 {@code LOWER(column) LIKE :pattern ESCAPE '\'} 使用；空或全空白输入返回 {@code null}。
     */
    public static String containsLower(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        return "%" + escape(trimmed.toLowerCase(Locale.ROOT)) + "%";
    }
}
