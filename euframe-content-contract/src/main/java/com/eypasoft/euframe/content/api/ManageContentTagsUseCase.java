package com.eypasoft.euframe.content.api;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.api.query.ContentTagView;

import java.util.Collection;
import java.util.List;

/**
 * 后台标签与检索同义词治理入站端口：分页查询标签用量、挖掘潜在同义词候选、人工审核归并/增补同义词及登记非同义词排除对。
 *
 * <p>归并语义：已挂载源别名的存量作品原子迁移至目标规范标签，后续新投稿填入别名时自动解析为规范标签，
 * 并同步驱动全文检索引擎（Meilisearch 与关系型兜底）实时扩展同义词等价召回。</p>
 */
public interface ManageContentTagsUseCase {

    enum TagFilter {
        ALL,
        WITH_ALIASES,
        ALIASED
    }

    /**
     * 按关联作品用量降序分页查询标签列表；{@code keyword} 同时匹配标签名称与下属同义词名称，页码从 1 开始。
     */
    default PageResult<ContentTagView.TagSummary> listTags(String keyword, int page, int size) {
        return listTags(keyword, TagFilter.ALL, null, page, size);
    }

    /**
     * 按关联作品用量降序与服务端同义词/限定词集条件分页查询标签列表，页码从 1 开始。
     */
    PageResult<ContentTagView.TagSummary> listTags(
            String keyword, TagFilter filter, Collection<Long> onlyTagIds, int page, int size
    );

    /**
     * 查询指定规范标签关联的全部同义词（按名称升序排列）。
     */
    List<ContentTagView.TagRef> aliasesOf(long canonicalTagId);

    /**
     * 将 {@code aliasTagId} 设为 {@code canonicalTagId} 的同义词，并将原先指向 {@code aliasTagId} 的历史别名扁平重定向至 {@code canonicalTagId}。
     */
    ContentTagView.AliasResult alias(long aliasTagId, long canonicalTagId, long operatorId);

    /**
     * 直接按名称为规范标签增补同义词：词条不存在时自动建档并绑定，已存在时按标准归并流程迁移存量作品。
     */
    ContentTagView.AliasResult addAliasByName(long canonicalTagId, String aliasName, long operatorId);

    /**
     * 解除指定标签的同义词映射关系（目标标签非同义词时幂等忽略；已迁移的历史作品保持不变）。
     */
    void removeAlias(long aliasTagId);

    /**
     * 基于词形归一化、领域双语词表、字形近似度与作品共现统计挖掘待审核同义词候选（自动剔除已排除对）。
     */
    List<ContentTagView.AliasCandidate> recommendCandidates(int limit);

    /**
     * 人工确认两个规范标签并非同义关系：写入排除表，后续候选挖掘永久跳过该无向标签对。
     */
    void excludeCandidatePair(long firstTagId, long secondTagId, long operatorId);
}
