package com.eypasoft.euframe.recommendation.engine.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 把一路召回的原始分数换成百分位：按分数从高到低，第 i 名（从 0 起）= 1 − i / n。
 *
 * <p>各路分数量纲毫不相干（标签权重和、相似度和、对数热度、时间戳），先在本路内换成百分位，加权相加才有意义，
 * 也不怕某一路的分数分布特别偏。同分按作品 id 从大到小，结果与遍历顺序无关。</p>
 */
final class Percentiles {
    private Percentiles() { }

    static Map<Long, Double> of(Map<Long, Double> scores) {
        List<Map.Entry<Long, Double>> entries = new ArrayList<>(scores.entrySet());
        entries.sort(Map.Entry.<Long, Double>comparingByValue(Comparator.reverseOrder())
                .thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())));
        Map<Long, Double> ranks = new HashMap<>();
        for (int index = 0; index < entries.size(); index++) {
            ranks.put(entries.get(index).getKey(), 1.0 - (double) index / entries.size());
        }
        return ranks;
    }
}
