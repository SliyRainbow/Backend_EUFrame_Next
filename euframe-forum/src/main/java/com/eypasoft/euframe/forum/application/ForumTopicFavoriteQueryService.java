package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.forum.application.port.in.TopicFavoriteQuery;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Set;

@Service
public class ForumTopicFavoriteQueryService implements TopicFavoriteQuery {
    private final ForumTopicPersistencePort topics;

    public ForumTopicFavoriteQueryService(ForumTopicPersistencePort topics) {
        this.topics = topics;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> favoritedTopicIds(long userId, Collection<Long> topicIds) {
        if (topicIds == null || topicIds.isEmpty()) return Set.of();
        List<Long> bounded = topicIds.stream().distinct().limit(MAX_IDS).toList();
        return topics.findFavoritedTopicIds(userId, bounded);
    }
}
