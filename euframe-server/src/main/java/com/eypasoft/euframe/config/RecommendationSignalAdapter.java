package com.eypasoft.euframe.config;

import com.eypasoft.euframe.engagement.collection.application.port.out.CollectionChangePort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.EngagementChangePort;
import com.eypasoft.euframe.recommendation.shared.application.port.out.RecommendationCachePort;
import com.eypasoft.euframe.user.identity.application.port.out.FollowChangePort;
import org.springframework.stereotype.Component;

/**
 * 点赞、评论、收藏、关注变了 → 作废他暂存的推荐，下次翻页按新输入重排（刚看过的记为曝光、会被挪后，
 * 前端按 id 去重，所以接着翻不会重复）。这几个模块都不依赖推荐模块，桥接放在组合根，
 * 与 {@link CommentNotificationAdapter} 同一套做法。
 *
 * <p>{@link RecommendationCachePort#evict} 本身就等事务提交后才删、失败只记告警，这里直接转过去。</p>
 */
@Component
public class RecommendationSignalAdapter implements EngagementChangePort, CollectionChangePort, FollowChangePort {
    private final RecommendationCachePort recommendations;

    public RecommendationSignalAdapter(RecommendationCachePort recommendations) {
        this.recommendations = recommendations;
    }

    @Override
    public void engagementChanged(long userId) {
        recommendations.evict(userId);
    }

    @Override
    public void collectionChanged(long ownerId) {
        recommendations.evict(ownerId);
    }

    @Override
    public void followingChanged(long followerId) {
        recommendations.evict(followerId);
    }
}
