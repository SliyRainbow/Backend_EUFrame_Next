package com.eypasoft.euframe.engagement.interaction.application;

import com.eypasoft.euframe.engagement.api.ArticleLikeQuery;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Set;

@Service
public class ArticleLikeQueryService implements ArticleLikeQuery {
    private final InteractionPersistencePort interactions;

    public ArticleLikeQueryService(InteractionPersistencePort interactions) {
        this.interactions = interactions;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> likedArticleIds(long userId, Collection<Long> articleIds) {
        if (articleIds == null || articleIds.isEmpty()) return Set.of();
        List<Long> bounded = articleIds.stream().distinct().limit(MAX_IDS).toList();
        return interactions.findLikedArticleIds(userId, bounded);
    }
}
