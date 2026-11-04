package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.content.domain.model.ArticleType;

import java.util.Map;
import java.util.Set;

/**
 * 兴趣画像：从一个人的互动与表态推出来，只在一次推荐会话里用，不落库。
 *
 * @param tagWeights     兴趣标签 → 权重：他比全站明显偏爱的标签，加上他自己选的（见 {@link InterestProfileBuilder}）
 * @param authorAffinity 作者 → 他的互动里有多大比例落在这位作者身上（0~1）
 * @param typeShare      作品类型 → 他的互动里各类型占的比例（0~1）
 * @param seedWeights    协同过滤的种子：他互动最强的若干部作品 → 互动权重
 * @param mutedTagIds    他不想看的标签：不当兴趣，带这些标签的候选排序时降权
 */
public record InterestProfile(
        Map<Long, Double> tagWeights,
        Map<Long, Double> authorAffinity,
        Map<ArticleType, Double> typeShare,
        Map<Long, Double> seedWeights,
        Set<Long> mutedTagIds
) {
    public static final InterestProfile EMPTY = new InterestProfile(Map.of(), Map.of(), Map.of(), Map.of(), Set.of());

    public InterestProfile {
        tagWeights = Map.copyOf(tagWeights);
        authorAffinity = Map.copyOf(authorAffinity);
        typeShare = Map.copyOf(typeShare);
        seedWeights = Map.copyOf(seedWeights);
        mutedTagIds = Set.copyOf(mutedTagIds);
    }
}
