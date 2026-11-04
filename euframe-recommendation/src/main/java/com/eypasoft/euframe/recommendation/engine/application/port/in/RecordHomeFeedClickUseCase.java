package com.eypasoft.euframe.recommendation.engine.application.port.in;

import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;

/** 他点开了首页推荐里的一部：线上指标里的点击。 */
public interface RecordHomeFeedClickUseCase {

    /**
     * 只记近期确实给他看过、而且还没点过的（按人去重，也挡住拿任意作品 id 刷点击），其余静默忽略。
     *
     * @param reason 卡片上显示的推荐理由那一路（前端把推荐接口给的原样带回）
     */
    void recordClick(long userId, long articleId, RecallChannel reason);
}
