package com.eypasoft.euframe.recommendation.engine.application.port.out;

import com.eypasoft.euframe.content.api.query.ContentScope;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationSession;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;

/**
 * 缓存推荐批次与近期曝光，供翻页复用排序并降低已展示作品的权重。
 * 每人只保留最近一次会话：换一换就换成新的一份。
 */
public interface RecommendationSessionStore {

    default Optional<RecommendationSession> find(long userId) {
        return find(userId, ContentScope.ALL);
    }

    Optional<RecommendationSession> find(long userId, ContentScope scope);

    /**
     * 按批次标识查询推荐会话快照，供用户在产生互动触发活跃会话失效后仍能完成当前已渲染批次的曝光与点击归因。
     */
    default Optional<RecommendationSession> findBatch(long userId, ContentScope scope, String batchId) {
        return find(userId, scope).filter(candidate -> candidate.batchId().equals(batchId));
    }

    void save(long userId, RecommendationSession session);

    /** 近几天给他看过的作品（排序时降权，免得一刷新又是这几部）。 */
    Set<Long> recentlyExposed(long userId);

    /** 刷新已展示作品的曝光时间，供后续推荐排序降权。 */
    void markExposed(long userId, Collection<Long> articleIds);
}
