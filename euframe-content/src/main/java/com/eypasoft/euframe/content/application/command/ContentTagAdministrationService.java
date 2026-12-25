package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.api.ManageContentTagsUseCase;
import com.eypasoft.euframe.content.application.port.out.ContentSearchIndexPort;
import com.eypasoft.euframe.content.application.port.out.ContentTagPort;
import com.eypasoft.euframe.content.api.query.ContentTagView;
import com.eypasoft.euframe.content.application.support.TagSynonymCandidateEngine;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 标签同义词治理与算法候选推荐应用服务。
 *
 * <p>并发安全契约：所有双标签写操作（{@link #alias}、{@link #addAliasByName}、{@link #excludeCandidatePair}）
 * 严格通过单次 {@link ContentTagPort#lock} 按主键升序获取行级锁，从根源上消除 AB/BA 死锁；
 * 数据库事务成功提交后再异步通知全文检索索引适配器消费脏队列与同义词词典。</p>
 */
@Service
public class ContentTagAdministrationService implements ManageContentTagsUseCase {
    static final int MAX_KEYWORD_LENGTH = 60;
    private static final int CANDIDATE_POOL_SIZE = 5_000;
    private static final int CO_OCCURRENCE_POOL_SIZE = 600;
    private static final int MAX_CANDIDATE_LIMIT = 50;

    private final ContentTagPort tags;
    private final ContentSearchIndexPort searchIndex;

    public ContentTagAdministrationService(ContentTagPort tags) {
        this(tags, Optional.empty());
    }

    @Autowired
    public ContentTagAdministrationService(ContentTagPort tags, Optional<ContentSearchIndexPort> searchIndex) {
        this.tags = tags;
        this.searchIndex = searchIndex.orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentTagView.TagSummary> listTags(
            String keyword, TagFilter filter, Collection<Long> onlyTagIds, int page, int size
    ) {
        String trimmed = keyword == null ? "" : keyword.trim();
        if (trimmed.length() > MAX_KEYWORD_LENGTH) trimmed = trimmed.substring(0, MAX_KEYWORD_LENGTH);
        TagFilter effectiveFilter = filter == null ? TagFilter.ALL : filter;
        return tags.find(trimmed, effectiveFilter, onlyTagIds,
                new PageWindow(Math.max(0, page - 1), PageSizePolicy.BACKOFFICE.resolve(size)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ContentTagView.TagRef> aliasesOf(long canonicalTagId) {
        return tags.aliasesOf(canonicalTagId);
    }

    @Override
    @Transactional
    public ContentTagView.AliasResult alias(long aliasTagId, long canonicalTagId, long operatorId) {
        if (aliasTagId == canonicalTagId) throw new BusinessException(400, "不能把标签设成它自己的同义词");
        Map<Long, ContentTagView.TagRef> locked = tags.lock(List.of(aliasTagId, canonicalTagId));
        ContentTagView.TagRef alias = locked.get(aliasTagId);
        ContentTagView.TagRef canonical = locked.get(canonicalTagId);
        if (alias == null || canonical == null) throw new BusinessException(404, "标签不存在");
        if (tags.aliasTargetOf(canonicalTagId).isPresent()) {
            throw new BusinessException(409, "「" + canonical.name() + "」本身是别的标签的同义词，请并到它的规范标签上");
        }
        int moved = tags.moveArticles(aliasTagId, canonicalTagId);
        tags.repointAliases(aliasTagId, canonicalTagId);
        tags.saveAlias(aliasTagId, canonicalTagId, operatorId);
        tags.purgeExclusionsOf(aliasTagId);
        notifySearchSynonymsAfterCommit(List.of(canonicalTagId));
        return new ContentTagView.AliasResult(alias, canonical, moved);
    }

    @Override
    @Transactional
    public ContentTagView.AliasResult addAliasByName(long canonicalTagId, String aliasName, long operatorId) {
        String cleaned = validateAliasName(aliasName);
        // 先在不持有 canonicalTagId 行锁的前提下幂等解析/创建别名词条，再委托 alias() 按主键升序一次性锁定双行，杜绝逆序加锁死锁；
        // 若后续校验发现 canonicalTagId 不存在（404）或自身为别名（409），当前事务整体回滚，不残留孤儿标签记录。
        long aliasTagId = tags.ensureTagByName(cleaned);
        if (aliasTagId == canonicalTagId) {
            throw new BusinessException(400, "同义词名称与当前规范标签相同，无需重复添加");
        }
        if (tags.canonicalTags(List.of(canonicalTagId)).isEmpty()) {
            throw new BusinessException(404, "规范标签不存在");
        }
        return alias(aliasTagId, canonicalTagId, operatorId);
    }

    @Override
    @Transactional
    public void removeAlias(long aliasTagId) {
        Optional<Long> previousCanonical = tags.aliasTargetOf(aliasTagId);
        tags.deleteAlias(aliasTagId);
        notifySearchSynonymsAfterCommit(previousCanonical.map(List::of).orElseGet(List::of));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ContentTagView.AliasCandidate> recommendCandidates(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, MAX_CANDIDATE_LIMIT));
        List<ContentTagView.TagSummary> pool = tags.loadCandidatePool(CANDIDATE_POOL_SIZE);
        if (pool.size() < 2) return List.of();
        List<ContentTagPort.TagCoOccurrence> coOccurrences = tags.loadCoOccurrences(2, CO_OCCURRENCE_POOL_SIZE);
        Set<ContentTagPort.TagPairKey> exclusions = tags.loadExcludedPairs();
        return TagSynonymCandidateEngine.discover(pool, coOccurrences, exclusions, safeLimit);
    }

    @Override
    @Transactional
    public void excludeCandidatePair(long firstTagId, long secondTagId, long operatorId) {
        if (firstTagId == secondTagId) throw new BusinessException(400, "排除的标签对不能是同一个标签");
        Map<Long, ContentTagView.TagRef> existing = tags.lock(List.of(firstTagId, secondTagId));
        if (existing.size() < 2) throw new BusinessException(404, "标签不存在");
        if (tags.aliasTargetOf(firstTagId).isPresent() || tags.aliasTargetOf(secondTagId).isPresent()) {
            throw new BusinessException(409, "已归并为同义词的标签无需登记排除关系");
        }
        tags.saveExcludedPair(ContentTagPort.TagPairKey.of(firstTagId, secondTagId), operatorId);
    }

    private static String validateAliasName(String raw) {
        if (raw == null || raw.isBlank()) throw new BusinessException(400, "请输入同义词名称");
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_KEYWORD_LENGTH) {
            throw new BusinessException(400, "同义词名称不能超过 " + MAX_KEYWORD_LENGTH + " 个字符");
        }
        if (trimmed.chars().anyMatch(Character::isISOControl)) {
            throw new BusinessException(400, "同义词名称包含非法控制字符");
        }
        return trimmed;
    }

    private void notifySearchSynonymsAfterCommit(Collection<Long> canonicalTagIds) {
        if (searchIndex == null) return;
        List<Long> snapshot = List.copyOf(canonicalTagIds);
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    searchIndex.onTagSynonymsMutated(snapshot);
                }
            });
        } else {
            searchIndex.onTagSynonymsMutated(snapshot);
        }
    }
}
