package com.eypasoft.euframe.meilisearch;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Meilisearch 检索响应投影。
 *
 * @param hits      按相关性或指定规则排好序的命中文档字段映射
 * @param totalHits 命中文档总数（页码模式下为按 {@code distinctAttribute} 去重后的精确总数，偏移模式下为估算总数）
 */
public record MeiliSearchResult(
        List<Map<String, Object>> hits,
        long totalHits
) {
    public MeiliSearchResult {
        hits = hits == null ? List.of() : List.copyOf(hits);
    }

    /**
     * 按返回顺序提取去重后的长整型业务主键（如 {@code articleId} 或 {@code id}）。
     */
    public List<Long> extractLongIds(String fieldName) {
        LinkedHashSet<Long> ordered = new LinkedHashSet<>();
        for (Map<String, Object> hit : hits) {
            Object raw = hit.get(fieldName);
            if (raw instanceof Number number) {
                ordered.add(number.longValue());
            } else if (raw instanceof String text && !text.isBlank()) {
                try {
                    ordered.add(Long.parseLong(text.trim()));
                } catch (NumberFormatException ignored) {
                    // 非数字主键直接跳过，不污染回填集合
                }
            }
        }
        return new ArrayList<>(ordered);
    }
}
