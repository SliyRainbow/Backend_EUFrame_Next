package com.eypasoft.euframe.recommendation.engine.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentScope;

import java.util.Collection;

/** 记录当前账号实际看到或打开的推荐卡片，由服务端验证批次及推荐理由。 */
public interface RecordRecommendationExposureUseCase {
    void record(RecommendationViewer viewer, String batchId, ContentScope scope,
                Collection<Long> articleIds, boolean clicked);
}
