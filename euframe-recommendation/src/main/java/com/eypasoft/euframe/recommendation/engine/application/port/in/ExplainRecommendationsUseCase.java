package com.eypasoft.euframe.recommendation.engine.application.port.in;

import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationExplanationView;

/**
 * 推荐的可解释性：让他看到推荐依据的兴趣，并能对具体的作品、作者、标签说不感兴趣
 * （《互联网信息服务算法推荐管理规定》第十六、十七条：公示基本原理，提供删除用户标签的功能）。
 */
public interface ExplainRecommendationsUseCase {

    /** 按权重从高到低，与排推荐时同一份画像；只用他在当前分级下看得到的作品推断。 */
    RecommendationExplanationView.InterestProfile interestProfile(long userId, ContentRating viewerRating);

    /** @throws com.eypasoft.euframe.common.exception.BusinessException 作品不存在或他看不到 */
    RecommendationExplanationView.FeedbackTargets feedbackTargets(long userId, long articleId, ContentRating viewerRating);
}
