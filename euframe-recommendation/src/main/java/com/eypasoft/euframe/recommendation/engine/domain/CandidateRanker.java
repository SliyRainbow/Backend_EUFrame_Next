package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.content.application.query.ContentFeatures;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 基于各召回通道百分位的个性化融合排序。
 *
 * <p>通道分数及归一化的作者亲和度、类型偏好加权后，应用近期曝光、屏蔽标签和会话种子抖动。
 * 百分位统一不同通道的分数量纲；{@link RecommendationReason} 使用同一份通道贡献选择推荐理由。</p>
 */
public final class CandidateRanker {
    /** 近期给他看过的作品：挪到后面但不删——作品少的时候还要靠它们把一页填满。 */
    static final double EXPOSURE_PENALTY = 0.3;
    /**
     * 带着他不想看的标签：沉到很后面但不删——一部作品挂着十几二十个标签，按一个标签整部删误伤太多；
     * 真没别的可推时，它们还能把一页填满。
     */
    static final double MUTED_TAG_PENALTY = 0.1;
    /** 随机抖动幅度：分数相近的作品每次「换一换」顺序不同；同一种子结果不变，所以能翻页。 */
    static final double JITTER = 0.10;

    /**
     * @param features 候选里查看者看得到的那些；不在其中的候选直接略去
     */
    public List<RankedCandidate> rank(CandidatePool pool, Map<Long, ContentFeatures> features, InterestProfile profile,
                                      Set<Long> recentlyExposed, long seed, RankingWeights weights) {
        return rank(pool, features, profile, recentlyExposed, Map.of(), seed, weights);
    }

    public List<RankedCandidate> rank(CandidatePool pool, Map<Long, ContentFeatures> features, InterestProfile profile,
                                      Set<Long> recentlyExposed, Map<Long, Double> recentViewMultipliers,
                                      long seed, RankingWeights weights) {
        return rank(pool, features, profile, recentlyExposed, recentViewMultipliers, Set.of(), seed, weights);
    }

    public List<RankedCandidate> rank(CandidatePool pool, Map<Long, ContentFeatures> features, InterestProfile profile,
                                      Set<Long> recentlyExposed, Map<Long, Double> recentViewMultipliers,
                                      Set<Long> familiarArticleIds, long seed, RankingWeights weights) {
        Map<RecallChannel, Map<Long, Double>> percentiles = percentiles(pool, features);
        double maxAuthorAffinity = max(profile.authorAffinity().values());
        double maxTypeShare = max(profile.typeShare().values());

        List<RankedCandidate> ranked = new ArrayList<>();
        for (long articleId : pool.articleIds()) {
            ContentFeatures work = features.get(articleId);
            if (work == null) continue;
            double score = 0;
            boolean exploration = true;
            Map<RecallChannel, Double> contributions = new EnumMap<>(RecallChannel.class);
            for (RecallChannel channel : pool.scoresOf(articleId).keySet()) {
                double contribution = weights.of(channel) * percentiles.get(channel).get(articleId);
                contributions.put(channel, contribution);
                score += contribution;
                exploration &= channel.isExploration();
            }
            if (maxAuthorAffinity > 0) {
                score += weights.authorAffinity()
                        * profile.authorAffinity().getOrDefault(work.authorId(), 0.0) / maxAuthorAffinity;
            }
            if (maxTypeShare > 0) {
                score += weights.typeAffinity() * profile.typeShare().getOrDefault(work.type(), 0.0) / maxTypeShare;
            }
            if (recentlyExposed.contains(articleId)) score *= EXPOSURE_PENALTY;
            score *= recentViewMultipliers.getOrDefault(articleId, 1.0);
            if (carriesAny(work, profile.mutedTagIds())) score *= MUTED_TAG_PENALTY;
            score *= 1 + JITTER * (2 * uniform(seed, articleId) - 1);
            double discoveryPriority = pool.scoresOf(articleId).containsKey(RecallChannel.DISCOVERY)
                    ? 0.01 + uniform(seed, articleId) : 0;
            if (recentlyExposed.contains(articleId)) discoveryPriority *= EXPOSURE_PENALTY;
            discoveryPriority *= recentViewMultipliers.getOrDefault(articleId, 1.0);
            if (carriesAny(work, profile.mutedTagIds())) discoveryPriority *= MUTED_TAG_PENALTY;
            ranked.add(new RankedCandidate(articleId, work.authorId(), work.type(), score, exploration, discoveryPriority,
                    familiarArticleIds.contains(articleId),
                    reason(articleId, RecommendationReason.explainingChannel(contributions), pool, work, profile)));
        }
        ranked.sort(Comparator.comparingDouble(RankedCandidate::score).reversed()
                .thenComparing(Comparator.comparingLong(RankedCandidate::articleId).reversed()));
        return ranked;
    }

    /** 每一路里只算看得到的候选，各自换成百分位（见 {@link Percentiles}）。 */
    private static Map<RecallChannel, Map<Long, Double>> percentiles(CandidatePool pool, Map<Long, ContentFeatures> features) {
        Map<RecallChannel, Map<Long, Double>> byChannel = new EnumMap<>(RecallChannel.class);
        for (long articleId : pool.articleIds()) {
            if (!features.containsKey(articleId)) continue;
            pool.scoresOf(articleId).forEach((channel, score) ->
                    byChannel.computeIfAbsent(channel, ignored -> new HashMap<>()).put(articleId, score));
        }
        Map<RecallChannel, Map<Long, Double>> percentiles = new EnumMap<>(RecallChannel.class);
        byChannel.forEach((channel, scores) -> percentiles.put(channel, Percentiles.of(scores)));
        return percentiles;
    }

    private static RecommendationReason reason(long articleId, RecallChannel channel, CandidatePool pool,
                                               ContentFeatures work, InterestProfile profile) {
        return new RecommendationReason(channel, switch (channel) {
            case SIMILAR, TITLE -> pool.anchorOf(articleId, channel);
            case INTEREST -> strongestInterest(work, profile.tagWeights());
            case FOLLOWING, TRENDING, FRESH, DISCOVERY -> null;
        });
    }

    /** 作品带着的兴趣标签里画像权重最高的；一样高取 id 小的。 */
    private static Long strongestInterest(ContentFeatures work, Map<Long, Double> interests) {
        Long strongest = null;
        double strongestWeight = 0;
        for (long tagId : work.tagIds()) {
            Double weight = interests.get(tagId);
            if (weight == null) continue;
            if (strongest == null || weight > strongestWeight || weight == strongestWeight && tagId < strongest) {
                strongest = tagId;
                strongestWeight = weight;
            }
        }
        return strongest;
    }

    private static boolean carriesAny(ContentFeatures work, Set<Long> tagIds) {
        if (tagIds.isEmpty()) return false;
        for (long tagId : work.tagIds()) {
            if (tagIds.contains(tagId)) return true;
        }
        return false;
    }

    private static double max(Iterable<Double> values) {
        double max = 0;
        for (double value : values) max = Math.max(max, value);
        return max;
    }

    /** (种子, 作品) → [0, 1) 的确定性均匀数（SplitMix64 的混合函数）。 */
    static double uniform(long seed, long articleId) {
        long z = seed * 0x9E3779B97F4A7C15L + articleId;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z ^= z >>> 31;
        return (z >>> 11) * 0x1.0p-53;
    }
}
