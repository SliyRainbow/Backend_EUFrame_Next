package com.eypasoft.euframe.recommendation.engine.domain;

import java.util.HashMap;
import java.util.Map;

/**
 * 按「候选 × 种子」累计召回分。相似、标题相近两路里，一部候选可以因为他互动过的好几部作品同时被召回：
 * 分数是各部种子的贡献之和，贡献最多的那部是锚点（{@link AnchoredScore}）。
 * 同一部种子的贡献先合在一起再比——互动共现一份、浏览共现一份，都算那部种子的。
 */
public final class SeedContributions {
    private final Map<Long, Map<Long, Double>> byCandidate = new HashMap<>();

    /** 不是正的有限值就不记：零分的候选不该被召回。 */
    public void add(long candidateId, long seedId, double contribution) {
        if (!(contribution > 0 && Double.isFinite(contribution))) return;
        byCandidate.computeIfAbsent(candidateId, ignored -> new HashMap<>()).merge(seedId, contribution, Double::sum);
    }

    /** 每部候选一份；贡献一样多的种子取 id 小的，结果与累计顺序无关。 */
    public Map<Long, AnchoredScore> scores() {
        Map<Long, AnchoredScore> scores = new HashMap<>();
        byCandidate.forEach((candidateId, bySeed) -> {
            double total = 0;
            double strongest = 0;
            long anchorId = 0;
            for (Map.Entry<Long, Double> seed : bySeed.entrySet()) {
                total += seed.getValue();
                if (seed.getValue() > strongest || seed.getValue() == strongest && seed.getKey() < anchorId) {
                    strongest = seed.getValue();
                    anchorId = seed.getKey();
                }
            }
            scores.put(candidateId, new AnchoredScore(total, anchorId));
        });
        return scores;
    }
}
