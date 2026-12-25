package com.eypasoft.euframe.engagement.collection.application;

import com.eypasoft.euframe.engagement.api.CollectedArticleQuery;
import com.eypasoft.euframe.engagement.collection.application.port.out.CollectionPersistencePort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class CollectedArticleQueryService implements CollectedArticleQuery {
    private final CollectionPersistencePort persistence;

    public CollectedArticleQueryService(CollectionPersistencePort persistence) {
        this.persistence = persistence;
    }

    @Override
    @Transactional(readOnly = true)
    public List<CollectedArticle> recentlyCollected(long userId, int limit) {
        if (userId <= 0 || limit <= 0) return List.of();
        return persistence.findRecentlyCollected(userId, Math.min(limit, MAX_LIMIT));
    }
}
