package com.eypasoft.euframe.commerce.evaluation.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.TreeMap;

/**
 * 公开评价的计数与评分汇总。
 *
 * <p>仅根据未屏蔽评价的星级、图片及默认好评计数计算，分档规则复用 {@link EvaluationSentiment}。
 * 系统默认好评计入总数和五星计数，同时单独提供数量。</p>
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
