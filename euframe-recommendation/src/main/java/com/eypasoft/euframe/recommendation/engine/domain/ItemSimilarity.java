package com.eypasoft.euframe.recommendation.engine.domain;

import java.util.Collection;
import java.util.Map;

/**
 * 物品协同过滤（item-based CF）：「和你喜欢的作品被同一批人喜欢过的作品」。
 *
 * <pre>
 *   相似度 sim(i, j) = 共同人数 / √(n_i × n_j) × 共同人数 / (共同人数 + λ)
 *   候选分   score(j) = Σ 种子权重(i) × sim(i, j)
 * </pre>
 *
 * <p>前半是二值互动向量的余弦；后半是按共同人数收缩：只有一个人同时互动过两部冷门作品时，余弦会是 1，
 * 等于让一个人说了算。λ = 3 时共同 3 人打五折，人越多越接近原值。候选分是 Sarwar 等（2001）的加权和。</p>
 *
 * <p>互动与浏览各记一份，浏览是更弱的信号，按 signalWeight 打折（见 CandidateRecall）。
 * 按种子分开累计：贡献最多的种子是推荐理由里提到的那部（{@link SeedContributions}）。</p>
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
