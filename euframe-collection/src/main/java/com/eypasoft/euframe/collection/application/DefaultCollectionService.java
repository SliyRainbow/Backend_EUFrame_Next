package com.eypasoft.euframe.collection.application;

import com.eypasoft.euframe.collection.application.port.in.DefaultCollectionUseCase;
import com.eypasoft.euframe.collection.application.port.out.ArticleCollectionAccessPort;
import com.eypasoft.euframe.collection.application.port.out.CollectionPersistencePort;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.cache.annotation.CacheEvict;

@Service
public class DefaultCollectionService implements DefaultCollectionUseCase {
    private final CollectionPersistencePort persistence;
    private final ArticleCollectionAccessPort access;

    public DefaultCollectionService(CollectionPersistencePort persistence, ArticleCollectionAccessPort access) {
        this.persistence = persistence;
        this.access = access;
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
        persistence.addToDefaultCollection(articleId, actorId);
        return true;
    }

    @Override
    @CacheEvict(cacheNames = "content-article", key = "#articleId")
    public boolean remove(long articleId, long actorId) {
        requireAccessible(articleId, actorId);
        persistence.removeFromDefaultCollection(articleId, actorId);
        return false;
    }

    private void requireAccessible(long articleId, long actorId) {
        if (actorId <= 0) throw new BusinessException(401, "请先登录");
        if (articleId <= 0 || !access.canCollect(articleId, actorId)) {
            throw new BusinessException(404, "文章不存在或不可收藏");
        }
    }
}
