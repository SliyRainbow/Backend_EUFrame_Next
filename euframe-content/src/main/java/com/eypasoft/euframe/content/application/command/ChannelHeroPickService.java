package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.ManageChannelHeroPicksUseCase;
import com.eypasoft.euframe.content.application.port.out.ChannelHeroPickPort;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.springframework.cache.annotation.CacheConfig;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 分区顶部 Hero 精选编排的应用服务：负责校验入选资格、乐观锁并发控制、推荐语同步及关联缓存淘汰。
 */
@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class ChannelHeroPickService implements ManageChannelHeroPicksUseCase {
    private final ChannelHeroPickPort store;

    public ChannelHeroPickService(ChannelHeroPickPort store) {
        this.store = store;
    }

    @Override
    @Transactional(readOnly = true)
    public ChannelPicks getChannelPicks(ArticleType type) {
        ArticleType requiredType = requireType(type);
        long version = store.readChannelVersion(requiredType, false);
        return new ChannelPicks(
                requiredType,
                ManageChannelHeroPicksUseCase.heroSlotCount(requiredType),
                version,
                store.listPicks(requiredType)
        );
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-feed", allEntries = true),
            @CacheEvict(cacheNames = "content-article", allEntries = true)
    })
    public ChannelPicks replaceChannelPicks(
            ArticleType type, List<WritePick> picks, long expectedVersion, long editorId
    ) {
        if (editorId <= 0) {
            throw new BusinessException(401, "请先登录");
        }
        ArticleType requiredType = requireType(type);
        if (expectedVersion < 0) {
            throw new BusinessException(400, "content.hero_picks.invalid_version", "精选配置版本号无效");
        }
        List<WritePick> normalized = normalizeAndValidate(picks);
        long currentVersion = store.readChannelVersion(requiredType, true);
        if (currentVersion != expectedVersion) {
            throw new BusinessException(
                    409, "content.hero_picks.conflict", "当前分区的精选配置已被其他编辑更新，请重新加载后再保存"
            );
        }

        Set<Long> previousIds = store.currentPickedIds(requiredType);
        Set<Long> targetIds = new LinkedHashSet<>(normalized.size());
        Set<Long> newlyAddedIds = new LinkedHashSet<>();
        for (WritePick pick : normalized) {
            targetIds.add(pick.articleId());
            if (!previousIds.contains(pick.articleId())) {
                newlyAddedIds.add(pick.articleId());
            }
        }

        if (!targetIds.isEmpty()
                && !store.existingChannelArticles(requiredType, targetIds).containsAll(targetIds)) {
            throw new BusinessException(
                    400, "content.hero_picks.type_mismatch", "所选作品不存在、已删除或不属于当前内容分区"
            );
        }
        if (!newlyAddedIds.isEmpty()
                && !store.publiclyAvailableArticles(requiredType, newlyAddedIds).containsAll(newlyAddedIds)) {
            throw new BusinessException(
                    400, "content.hero_picks.unavailable", "新选入的作品必须处于已发布、公开可见且作者账号正常状态"
            );
        }

        Set<Long> removedIds = new LinkedHashSet<>(previousIds);
        removedIds.removeAll(targetIds);
        store.replaceChannelPicks(requiredType, normalized, removedIds, editorId);

        return new ChannelPicks(
                requiredType,
                ManageChannelHeroPicksUseCase.heroSlotCount(requiredType),
                currentVersion + 1,
                store.listPicks(requiredType)
        );
    }

    private static ArticleType requireType(ArticleType type) {
        if (type == null) {
            throw new BusinessException(400, "content.hero_picks.missing_type", "请选择内容分区");
        }
        return type;
    }

    private static List<WritePick> normalizeAndValidate(List<WritePick> picks) {
        if (picks == null) {
            throw new BusinessException(400, "content.hero_picks.invalid", "精选列表不能为空引用");
        }
        if (picks.size() > MAX_PICKS_PER_CHANNEL) {
            throw new BusinessException(
                    400, "content.hero_picks.too_many", "单个分区最多配置 " + MAX_PICKS_PER_CHANNEL + " 篇精选作品"
            );
        }
        Set<Long> seenIds = new LinkedHashSet<>(picks.size());
        List<WritePick> result = new ArrayList<>(picks.size());
        for (WritePick pick : picks) {
            if (pick == null || pick.articleId() <= 0) {
                throw new BusinessException(400, "content.hero_picks.invalid_article", "包含无效的作品 ID");
            }
            if (!seenIds.add(pick.articleId())) {
                throw new BusinessException(400, "content.hero_picks.duplicate_article", "同一篇作品不能重复加入精选");
            }
            String normalizedText = pick.recommendation() == null
                    ? ""
                    : pick.recommendation().strip().replaceAll("\\s+", " ");
            if (normalizedText.length() > MAX_RECOMMENDATION_LENGTH) {
                throw new BusinessException(
                        400,
                        "content.hero_picks.recommendation_too_long",
                        "推荐语不能超过 " + MAX_RECOMMENDATION_LENGTH + " 字"
                );
            }
            result.add(new WritePick(pick.articleId(), normalizedText));
        }
        return List.copyOf(result);
    }
}
