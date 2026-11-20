package com.eypasoft.euframe.recommendation.engine.application.port.in;

import com.eypasoft.euframe.recommendation.engine.application.query.HomeFeedMetricsView;

/** 首页个性化推荐的线上指标：后台看各路召回（推荐理由）的曝光、点击与点击率。 */
public interface HomeFeedMetricsQuery {

    /** 最多回看这么多天。 */
    int MAX_DAYS = 90;

    /** 最近 days 天（含今天，按业务时区）；不在 1 ~ {@link #MAX_DAYS} 之间的按边界取。 */
    HomeFeedMetricsView recentMetrics(int days);

    HomeFeedMetricsView recentMetrics(int days, String scope);
}
