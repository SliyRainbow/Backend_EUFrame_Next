package com.eypasoft.euframe.recommendation.engine.domain;

import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 推荐理由：从召回这部作品的几路里挑一路说给他听，带上佐证。
 *
 * <p>挑哪一路（{@link #explainingChannel}）：关注的人发布的最先说——那是他自己的选择，也最好懂；
 * 其次是画像那几路（兴趣、相似、标题相近）里对分数贡献最大的；都没有才说热门或新作。
 * 贡献 = 路权重 × 本路百分位，和排序同一口径，所以说出来的就是它排到这里的主要原因。</p>
 *
 * @param channel    说给他听的那一路
 * @param evidenceId 佐证：相似、标题相近两路是他互动过的那部作品（锚点），兴趣一路是作品带着的兴趣标签里
 *                   画像权重最高的那个；其余几路不需要佐证，为 null
 */
public record RecommendationReason(RecallChannel channel, Long evidenceId) {

    public RecommendationReason {
        Objects.requireNonNull(channel, "channel");
    }

    /** @param contributions 召回它的每一路对它的分数贡献，至少一路 */
    public static RecallChannel explainingChannel(Map<RecallChannel, Double> contributions) {
        if (contributions.containsKey(RecallChannel.FOLLOWING)) return RecallChannel.FOLLOWING;
        return strongest(contributions, false)
                .or(() -> strongest(contributions, true))
                .orElseThrow(() -> new IllegalArgumentException("A candidate is recalled by at least one channel"));
    }

    /** 画像几路（或探索几路）里贡献最大的；一样大时取枚举里靠前的，结果与遍历顺序无关。 */
    private static Optional<RecallChannel> strongest(Map<RecallChannel, Double> contributions, boolean exploration) {
        return contributions.entrySet().stream()
                .filter(entry -> entry.getKey() != RecallChannel.FOLLOWING && entry.getKey().isExploration() == exploration)
                .max(Map.Entry.<RecallChannel, Double>comparingByValue()
                        .thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())))
                .map(Map.Entry::getKey);
    }
}
