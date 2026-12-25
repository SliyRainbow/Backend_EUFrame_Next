package com.eypasoft.euframe.common.utils;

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
}
