package com.eypasoft.euframe.recommendation.engine.domain;

/**
 * 推荐排序的融合权重，包含召回通道、作者亲和度和类型偏好。
 *
 * <p>默认值兼顾相关性与作者、内容覆盖率。调整前应使用
 * {@code RecommendationOfflineEvaluationTest} 及线上召回指标验证，避免依据单次样本变更权重。</p>
 */
public record RankingWeights(
        double interest,
        double similar,
        double title,
        double following,
        double trending,
        double fresh,
        double authorAffinity,
        double typeAffinity
) {
    public static final RankingWeights DEFAULT = new RankingWeights(0.35, 0.30, 0.15, 0.20, 0.15, 0.10, 0.10, 0.05);

    /** 负的权重会把一路召回反过来用，NaN 会让排序失去意义：都是配错了，当场拒绝。 */
    public RankingWeights {
        for (double weight : new double[] {interest, similar, title, following, trending, fresh, authorAffinity, typeAffinity}) {
            if (!(weight >= 0) || Double.isInfinite(weight)) {
                throw new IllegalArgumentException("Ranking weights must be finite and non-negative");
            }
        }
    }

    public double of(RecallChannel channel) {
        return switch (channel) {
            case INTEREST -> interest;
            case SIMILAR -> similar;
            case TITLE -> title;
            case FOLLOWING -> following;
            case TRENDING -> trending;
            case FRESH -> fresh;
            case DISCOVERY -> 0.10;
        };
    }
}
