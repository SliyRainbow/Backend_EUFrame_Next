package com.eypasoft.euframe.commerce.evaluation.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.TreeMap;

/**
 * 一件商品的评价汇总：共几条、平均几星、各星级分别几条、带图的几条。
 *
 * <p>只统计<strong>公开展示</strong>的评价——被屏蔽的评价不出现在列表里，
 * 却还算进平均分，买家就会看到一个跟列表对不上的数字。</p>
 *
 * <p>存储层只交出「各星级计数」「带图计数」「默认好评计数」这几个事实，平均分、好中差计数都在这里由它们推出：
 * 分档规则只在 {@link EvaluationSentiment} 定义一次，汇总不另起一套。</p>
 *
 * <p>系统默认好评照样计入总数与好评（与淘宝、京东的口径一致），同时单独给出条数，
 * 让买家知道好评里有多少不是买家亲口说的。</p>
 *
 * @param countByScore   键为 1–5 星，缺的星级按 0 处理
 * @param systemDefaults 其中系统默认好评的条数（已含在 5 星计数里）
 */
public record EvaluationSummary(Map<Integer, Long> countByScore, long withImages, long systemDefaults) {

    private static final EvaluationSummary EMPTY = new EvaluationSummary(Map.of(), 0, 0);

    public EvaluationSummary {
        TreeMap<Integer, Long> complete = new TreeMap<>();
        for (int score = 1; score <= 5; score++) {
            long count = countByScore == null ? 0L : countByScore.getOrDefault(score, 0L);
            if (count < 0) throw new IllegalArgumentException("count must not be negative");
            complete.put(score, count);
        }
        countByScore = Map.copyOf(complete);
        if (withImages < 0) throw new IllegalArgumentException("withImages must not be negative");
        if (systemDefaults < 0 || systemDefaults > countByScore.get(ProductEvaluation.SYSTEM_DEFAULT_SCORE)) {
            throw new IllegalArgumentException("system defaults are five-star evaluations and cannot outnumber them");
        }
    }

    public static EvaluationSummary empty() {
        return EMPTY;
    }

    public long total() {
        return countByScore.values().stream().mapToLong(Long::longValue).sum();
    }

    /**
     * 平均星数，保留一位小数；没有评价时为 null。
     *
     * <p>null 而不是 0：「0 分」读起来是"极差"，而这里的真实含义是"还没人评"，
     * 展示层要画的是"暂无评价"。</p>
     */
    public BigDecimal averageScore() {
        long total = total();
        if (total == 0) return null;
        long weighted = countByScore.entrySet().stream()
                .mapToLong(entry -> entry.getKey() * entry.getValue())
                .sum();
        return BigDecimal.valueOf(weighted).divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP);
    }

    public long countOf(EvaluationSentiment sentiment) {
        long count = 0;
        for (int score = sentiment.minScore(); score <= sentiment.maxScore(); score++) {
            count += countByScore.get(score);
        }
        return count;
    }
}
