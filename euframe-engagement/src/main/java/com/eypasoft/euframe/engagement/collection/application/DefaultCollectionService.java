package com.eypasoft.euframe.engagement.collection.application;

import com.eypasoft.euframe.engagement.collection.application.port.in.DefaultCollectionUseCase;
import com.eypasoft.euframe.engagement.collection.application.port.out.ArticleCollectionAccessPort;
import com.eypasoft.euframe.engagement.collection.application.port.out.CollectionChangePort;
import com.eypasoft.euframe.engagement.collection.application.port.out.CollectionPersistencePort;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CacheConfig;

@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class DefaultCollectionService implements DefaultCollectionUseCase {
    private final CollectionPersistencePort persistence;
    private final ArticleCollectionAccessPort access;
    private final CollectionChangePort collectionChanges;

    public DefaultCollectionService(CollectionPersistencePort persistence, ArticleCollectionAccessPort access,
                                    CollectionChangePort collectionChanges) {
        this.persistence = persistence;
        this.access = access;
        this.collectionChanges = collectionChanges;
    }

    @Override
    @Transactional(readOnly = true)
    public Status getStatus(long articleId, long actorId) {
        requireAccessible(articleId, actorId);
        return new Status(persistence.isInDefaultCollection(articleId, actorId));
    }

    @Override
    @CacheEvict(cacheNames = "content-article", key = "#articleId")
    public boolean add(long articleId, long actorId) {
        requireAccessible(articleId, actorId);
        if (persistence.addToDefaultCollection(articleId, actorId)) collectionChanges.collectionChanged(actorId);
        return true;
    }

    @Override
    @CacheEvict(cacheNames = "content-article", key = "#articleId")
    public boolean remove(long articleId, long actorId) {
        requireAccessible(articleId, actorId);
        if (persistence.removeFromDefaultCollection(articleId, actorId)) collectionChanges.collectionChanged(actorId);
        return false;
    }

    private void requireAccessible(long articleId, long actorId) {
        if (actorId <= 0) throw new BusinessException(401, "请先登录");
        if (articleId <= 0 || !access.canCollect(articleId, actorId)) {
            throw new BusinessException(404, "文章不存在或不可收藏");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Settings getSettings(long actorId) {
        if (actorId <= 0) throw new BusinessException(401, "请先登录");
        return new Settings(persistence.defaultVisibility(actorId));
    }

    @Override
    @Transactional
    public Settings updateSettings(long actorId, CollectionVisibility visibility) {
        if (actorId <= 0) throw new BusinessException(401, "请先登录");
        if (visibility == null) throw new BusinessException(400, "请选择收藏可见范围");
        persistence.setDefaultVisibility(actorId, visibility);
        return new Settings(visibility);
    }
}
