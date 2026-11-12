package com.eypasoft.euframe.recommendation.engine.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationPage;

/**
 * 首页「推荐」。登录且开着个性化的人按兴趣推荐；游客与关掉个性化的人是热度排序（与首页热度同一口径）。
 */
public interface GetRecommendationsUseCase {

    /**
     * @param seed 「换一换」的种子，只在第一页传：个性化时是会话的键，热度时是打乱的种子。
     *             第一页不传时，个性化推荐由服务端生成新会话；后续页种子随游标走，不用再传
     */
    default RecommendationPage page(RecommendationViewer viewer, String cursor, int size, Long seed) {
        return page(viewer, cursor, size, seed, ContentScope.ALL);
    }

    RecommendationPage page(RecommendationViewer viewer, String cursor, int size, Long seed, ContentScope scope);
}
