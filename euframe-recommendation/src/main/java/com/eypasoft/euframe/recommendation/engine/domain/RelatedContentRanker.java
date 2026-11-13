package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.content.application.query.ContentFeatures;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 按作品相似度、标题、标签、作者和热度计算相关推荐。
 *
 * <p>各通道通过 {@link Percentiles} 统一量纲。排序不依赖查看者身份，可按作品缓存候选；
 * 优先限制同一作者最多 {@value #MAX_PER_AUTHOR} 部，候选不足时再按得分补齐。</p>
 */
public final class RelatedContentRanker {
    static final int MAX_PER_AUTHOR = 2;
    static final double SAME_TYPE_BONUS = 0.10;

    /** 相关推荐的来源。 */
    public enum Source {
        SIMILAR(0.35), TITLE(0.30), TAGS(0.20), SAME_AUTHOR(0.08), TRENDING(0.07);

        private final double weight;

        Source(double weight) {
            this.weight = weight;
        }
    }

    /**
     * @param sources    各路的原始分数（量纲各不相同）
     * @param candidates 候选里查看者看得到的那些：不在其中的直接略去（协同过滤那一路的候选不经可见性过滤，靠这里挡）
     */
    public List<Long> rank(ContentFeatures subject, Map<Source, Map<Long, Double>> sources,
                           Map<Long, ContentFeatures> candidates, int limit) {
        Map<Long, Double> scores = new HashMap<>();
        sources.forEach((source, raw) -> {
            Map<Long, Double> visible = new HashMap<>();
            raw.forEach((articleId, score) -> {
                if (articleId != subject.articleId() && candidates.containsKey(articleId)) visible.put(articleId, score);
            });
            Percentiles.of(visible).forEach((articleId, percentile) ->
                    scores.merge(articleId, source.weight * percentile, Double::sum));
        });
        scores.replaceAll((articleId, score) ->
                candidates.get(articleId).type() == subject.type() ? score + SAME_TYPE_BONUS : score);

        List<Long> ordered = new ArrayList<>(scores.keySet());
        ordered.sort(Comparator.<Long>comparingDouble(scores::get).reversed().thenComparing(Comparator.reverseOrder()));

        List<Long> picked = new ArrayList<>(Math.min(limit, ordered.size()));
        List<Long> overflow = new ArrayList<>();
        Map<Long, Integer> perAuthor = new HashMap<>();
        for (long articleId : ordered) {
            if (picked.size() >= limit) break;
            long authorId = candidates.get(articleId).authorId();
            if (perAuthor.merge(authorId, 1, Integer::sum) <= MAX_PER_AUTHOR) picked.add(articleId);
            else overflow.add(articleId);
        }
        for (long articleId : overflow) {
            if (picked.size() >= limit) break;
            picked.add(articleId);
        }
        return picked;
    }
}
