package com.eypasoft.euframe.recommendation.engine.application.query;

import java.time.LocalDate;
import java.util.List;

/**
 * 首页个性化推荐的线上指标：按推荐理由（召回它的那一路）的曝光与点击，都按人去重
 * （近 3 天同一人同一部只算一次）。理由的取值：FOLLOWING、INTEREST、SIMILAR、TITLE、TRENDING、FRESH。
 *
 * @param totals 这段时间按理由的合计，每个理由一行、顺序固定，没有数据的全为 0
 * @param days   每天每个理由一行，按日期、理由排；没有数据的不列
 */
public record HomeFeedMetricsView(LocalDate from, LocalDate to, List<ReasonTotal> totals, List<DailyStat> days) {

    public HomeFeedMetricsView {
        totals = List.copyOf(totals);
        days = List.copyOf(days);
    }

    public record ReasonTotal(String reason, long impressions, long clicks) { }

    public record DailyStat(LocalDate date, String reason, long impressions, long clicks) { }
}
