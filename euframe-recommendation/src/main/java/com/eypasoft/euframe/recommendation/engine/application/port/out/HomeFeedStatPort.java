package com.eypasoft.euframe.recommendation.engine.application.port.out;

import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 首页推荐线上指标的计数（按天、按推荐理由），只增不改。 */
public interface HomeFeedStatPort {

    /** 给这一天各理由的曝光数分别加上 counts 里的数。 */
    void addImpressions(LocalDate day, Map<RecallChannel, Integer> counts);

    void addClick(LocalDate day, RecallChannel reason);

    /** 按分区记录真实可见曝光与点击；旧版接口产生的记录保留在 LEGACY 范围。 */
    default void addObserved(LocalDate day, String scope, Map<RecallChannel, Integer> impressions, Map<RecallChannel, Integer> clicks) {
        addImpressions(day, impressions);
        clicks.forEach((reason, count) -> { for (int index = 0; index < count; index++) addClick(day, reason); });
    }

    /** from ~ to（含两端）每天每个理由一行，按日期、理由排；没有计数的不列。 */
    List<DailyStat> find(LocalDate from, LocalDate to);

    default List<DailyStat> find(LocalDate from, LocalDate to, String scope) { return find(from, to); }

    record DailyStat(LocalDate day, RecallChannel reason, long impressions, long clicks) { }
}
