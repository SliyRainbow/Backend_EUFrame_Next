package com.eypasoft.euframe.recommendation.feedback.application.port.in;

import com.eypasoft.euframe.recommendation.feedback.domain.NegativeFeedback;

/** 推荐引擎读他的「不感兴趣」。 */
public interface NegativeFeedbackQuery {

    /** 标签已换成规范标签；作品只取最近 {@link ManageRecommendationFeedbackUseCase#MAX_DISMISSED_ARTICLES} 部。 */
    NegativeFeedback feedbackOf(long userId);
}
