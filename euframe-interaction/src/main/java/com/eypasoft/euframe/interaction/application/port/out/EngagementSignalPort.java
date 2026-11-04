package com.eypasoft.euframe.interaction.application.port.out;

import com.eypasoft.euframe.interaction.application.port.in.ArticleEngagementQuery.CoEngagement;
import com.eypasoft.euframe.interaction.application.port.in.ArticleEngagementQuery.Engagement;

import java.util.Collection;
import java.util.List;

/** 只读的互动统计，供其它模块（推荐）消费；和点赞、评论的写路径分开，互不牵连。 */
public interface EngagementSignalPort {
    List<Engagement> findRecentEngagements(long userId, int limit);

    List<CoEngagement> findCoEngagements(Collection<Long> seedArticleIds, long viewerId, int perSeedLimit);
}
