package com.eypasoft.euframe.recommendation.engine.domain;

import java.util.Collection;
import java.util.Map;

/**
 * 基于共同互动的作品协同相似度。
 *
 * <p>相似度为二值互动余弦乘以共同人数收缩系数，候选分为各种子加权贡献之和。
 * 互动与浏览分别计算，浏览按 signalWeight 降权；{@link SeedContributions} 记录主要种子贡献。</p>
 */
public final class ItemSimilarity {
    static final double SHRINKAGE = 3.0;

    private ItemSimilarity() { }

    public static double of(int shared, int seedEngagers, int articleEngagers) {
        if (shared <= 0 || seedEngagers <= 0 || articleEngagers <= 0) return 0;
        double cosine = shared / Math.sqrt((double) seedEngagers * articleEngagers);
        return cosine * shared / (shared + SHRINKAGE);
    }

    /** 候选 j 从种子 i 得到 signalWeight × 种子权重(i) × sim(i, j)；已不在画像里的种子不计。 */
    public static void accumulate(Collection<CoOccurrence> coOccurrences, Map<Long, Double> seedWeights,
                                  double signalWeight, SeedContributions contributions) {
        for (CoOccurrence co : coOccurrences) {
            Double seedWeight = seedWeights.get(co.seedArticleId());
            if (seedWeight == null) continue;
            contributions.add(co.articleId(), co.seedArticleId(),
                    signalWeight * seedWeight * of(co.shared(), co.seedUsers(), co.articleUsers()));
        }
    }
}
