package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.api.ManageContentTagsUseCase.TagFilter;
import com.eypasoft.euframe.content.api.query.ContentTagView;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 标签、标签同义词映射与候选排除记录持久化出站端口。涉及归并的多步写操作须在调用方同一数据库事务内执行。
 */
public interface ContentTagPort {

    record TagPairKey(long lowId, long highId) {
        public TagPairKey {
            if (lowId >= highId) throw new IllegalArgumentException("lowId must be < highId");
        }

        public static TagPairKey of(long first, long second) {
            return first < second ? new TagPairKey(first, second) : new TagPairKey(second, first);
        }
    }

    record TagCoOccurrence(long tagLowId, long tagHighId, int sharedArticles) {
    }

    default PageResult<ContentTagView.TagSummary> find(String keyword, PageWindow page) {
        return find(keyword, TagFilter.ALL, null, page);
    }

    PageResult<ContentTagView.TagSummary> find(
            String keyword, TagFilter filter, Collection<Long> onlyTagIds, PageWindow page
    );

    Map<Long, ContentTagView.TagRef> canonicalTags(Collection<Long> tagIds);

    List<ContentTagView.TagRef> aliasesOf(long canonicalTagId);

    /**
     * 按主键升序锁定指定标签集合（固定加锁顺序以防止并发死锁），返回实际存在的标签映射。
     */
    Map<Long, ContentTagView.TagRef> lock(Collection<Long> tagIds);

    /**
     * 按规范化名称查找或创建标签记录并返回主键（已存在时保留既有显示名称）。
     */
    long ensureTagByName(String name);

    /**
     * 查询指定标签当前指向的目标规范标签主键；自身为规范标签时返回空。
     */
    Optional<Long> aliasTargetOf(long tagId);

    /**
     * 将挂载 {@code fromTagId} 的作品原子迁移至 {@code toTagId}（已挂载目标标签的作品自动去重），返回受影响的原关联行数。
     */
    int moveArticles(long fromTagId, long toTagId);

    /**
     * 将原先指向 {@code fromCanonicalId} 的下属同义词统一重定向至 {@code toCanonicalId}，保持单层扁平映射。
     */
    void repointAliases(long fromCanonicalId, long toCanonicalId);

    /**
     * 新增或覆盖同义词映射记录。
     */
    void saveAlias(long aliasTagId, long canonicalTagId, long operatorId);

    void deleteAlias(long aliasTagId);

    /**
     * 清理涉及已归并别名标签的失效排除对记录。
     */
    void purgeExclusionsOf(long tagId);

    /**
     * 加载当前尚未被并入其他标签的活跃规范标签池（按关联作品数降序截断）。
     */
    List<ContentTagView.TagSummary> loadCandidatePool(int limit);

    /**
     * 加载在作品中成对共现达到阈值且未处于排除表内的中英双语规范标签对统计。
     */
    List<TagCoOccurrence> loadCoOccurrences(int minSharedArticles, int limit);

    /**
     * 加载人工标记的非同义词排除对集合。
     */
    Set<TagPairKey> loadExcludedPairs();

    /**
     * 幂等保存人工标记的非同义词排除对。
     */
    void saveExcludedPair(TagPairKey pair, long operatorId);
}
