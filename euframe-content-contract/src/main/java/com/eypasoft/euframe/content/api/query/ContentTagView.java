package com.eypasoft.euframe.content.api.query;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

/**
 * 标签与同义词治理对外视图契约。
 */
public final class ContentTagView {
    private ContentTagView() {
    }

    /**
     * 标签标识与展示名称。
     */
    public record TagRef(@JsonSerialize(using = ToStringSerializer.class) long id, String name) {
    }

    /**
     * 后台标签分页列表项。
     *
     * @param usageCount 关联作品总数（含各发布状态，反映后台全量标签挂载规模）
     * @param canonical  若当前标签已作为同义词并入其他标签，则为目标规范标签；当前标签自身为规范标签时为 {@code null}
     * @param aliasCount 归并至当前规范标签名下的同义词数量
     */
    public record TagSummary(
            @JsonSerialize(using = ToStringSerializer.class) long id,
            String name,
            int usageCount,
            TagRef canonical,
            int aliasCount
    ) {
    }

    /**
     * 标签同义词归并结果。
     *
     * @param movedArticles 从源别名标签迁移至目标规范标签的作品数量（已同时挂载规范标签的作品自动去重）
     */
    public record AliasResult(TagRef alias, TagRef canonical, int movedArticles) {
    }

    /**
     * 算法挖掘出的潜在同义标签候选对，供编辑或管理员人工审核采纳或排除。
     *
     * @param alias             建议作为别名并入的源标签
     * @param canonical         建议保留为主词的规范标签
     * @param reasonCode        命中策略编码（{@code LEXICAL_NORMALIZED} / {@code DOMAIN_LEXICON} / {@code NAME_SIMILARITY} / {@code BILINGUAL_CO_OCCURRENCE}）
     * @param confidencePercent 算法综合置信度百分比（0~100）
     * @param sharedArticles    两个标签在同一作品上共现的次数
     */
    public record AliasCandidate(
            TagSummary alias,
            TagSummary canonical,
            String reasonCode,
            int confidencePercent,
            int sharedArticles
    ) {
    }
}
