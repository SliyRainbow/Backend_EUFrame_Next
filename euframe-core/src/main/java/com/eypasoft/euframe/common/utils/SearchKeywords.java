package com.eypasoft.euframe.common.utils;

/**
 * 搜索关键词归一化工具：去除首尾空白、将空/纯空白输入映射为 {@code null}，并支持可选最大长度截断。
 */
public final class SearchKeywords {
    private SearchKeywords() {
    }

    /**
     * 去除关键词首尾空白；若输入为 {@code null} 或仅包含空白字符则返回 {@code null}。
     */
    public static String normalize(String keyword) {
        if (keyword == null || keyword.isBlank()) return null;
        String trimmed = keyword.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 归一化关键词并在超出 {@code maxLength} 时截断至指定最大长度。
     */
    public static String normalize(String keyword, int maxLength) {
        if (maxLength <= 0) throw new IllegalArgumentException("maxLength must be positive");
        String normalized = normalize(keyword);
        if (normalized == null) return null;
        return normalized.length() <= maxLength ? normalized : normalized.substring(0, maxLength);
    }
}
