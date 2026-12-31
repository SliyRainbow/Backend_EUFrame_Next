package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.user.api.UserForumStatisticsProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 个人主页论坛统计（user-contract 契约的论坛侧实现）。 */
@Service
public class ForumUserStatisticsService implements UserForumStatisticsProvider {
    private final ForumTopicPersistencePort topics;

    public ForumUserStatisticsService(ForumTopicPersistencePort topics) {
        this.topics = topics;
    }

    @Override
    @Transactional(readOnly = true)
    public long publishedTopicCount(Long userId) {
        if (userId == null || userId <= 0) return 0;
        return topics.countPublishedByAuthor(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public long favoriteTopicCount(Long userId) {
        if (userId == null || userId <= 0) return 0;
        return topics.countFavoritesByUser(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public UserForumStatistics getStatistics(Long userId, boolean includeFavorites) {
        if (userId == null || userId <= 0) return new UserForumStatistics(0L, 0L);
        ForumTopicPersistencePort.UserTopicCounts counts = topics.countUserTopics(userId, includeFavorites);
        return new UserForumStatistics(counts.publishedCount(), counts.favoriteCount());
    }
}
