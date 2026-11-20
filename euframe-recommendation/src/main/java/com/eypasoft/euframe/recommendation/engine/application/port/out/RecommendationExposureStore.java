package com.eypasoft.euframe.recommendation.engine.application.port.out;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;

import java.time.LocalDate;
import java.util.Map;

/** 每日、账号、分区及作品的推荐曝光和点击去重，只保留短期派生数据。 */
public interface RecommendationExposureStore {
    Map<Long, Receipt> record(long userId, ContentScope scope, LocalDate day, Map<Long, RecallChannel> articles, boolean clicked);

    record Receipt(boolean firstImpression, boolean firstClick, RecallChannel reason) { }
}
