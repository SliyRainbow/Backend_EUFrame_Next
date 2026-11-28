package com.eypasoft.euframe.recommendation.engine.application.port.out;

import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 首页推荐线上指标的计数（按天、按推荐理由），只增不改。 */
public interface HomeFeedStatPort {

    /** Records observed impressions and clicks for a verified recommendation batch and scope. */
    void addObserved(LocalDate day, String scope, Map<RecallChannel, Integer> impressions, Map<RecallChannel, Integer> clicks);

    /** from ~ to（含两端）每天每个理由一行，按日期、理由排；没有计数的不列。 */
    List<DailyStat> find(LocalDate from, LocalDate to);

    default List<DailyStat> find(LocalDate from, LocalDate to, String scope) { return find(from, to); }

    record DailyStat(LocalDate day, RecallChannel reason, long impressions, long clicks) { }
}
