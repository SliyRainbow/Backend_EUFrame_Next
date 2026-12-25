package com.eypasoft.euframe.meilisearch;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Meilisearch 索引结构与相关性排序规则配置。
 *
 * @param searchableAttributes 按相关性优先级排列的可检索字段列表
 * @param filterableAttributes 允许出现在过滤表达式中的字段列表
 * @param sortableAttributes   允许参与显式排序的字段列表
 * @param rankingRules         桶式相关性排序规则链
 * @param distinctAttribute    结果去重归并字段（例如长篇小说分块归并到同一作品 ID）；无需去重时为 {@code null}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MeiliIndexSettings(
        List<String> searchableAttributes,
        List<String> filterableAttributes,
        List<String> sortableAttributes,
        List<String> rankingRules,
        String distinctAttribute
) {
    public MeiliIndexSettings {
        searchableAttributes = searchableAttributes == null ? null : List.copyOf(searchableAttributes);
        filterableAttributes = filterableAttributes == null ? null : List.copyOf(filterableAttributes);
        sortableAttributes = sortableAttributes == null ? null : List.copyOf(sortableAttributes);
        rankingRules = rankingRules == null ? null : List.copyOf(rankingRules);
    }
}
