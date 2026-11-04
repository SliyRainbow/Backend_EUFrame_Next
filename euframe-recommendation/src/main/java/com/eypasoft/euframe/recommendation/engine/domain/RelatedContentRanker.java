package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.content.application.query.ContentFeatures;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 详情页「相关推荐」的排序。只看这部作品本身、不看查看者是谁，所以可以按作品整份缓存。
 *
 * <pre>
 *   分数 = 0.35 × 相似（看过、赞过它的人还看了什么）+ 0.30 × 标题相近（多半是同一系列）
 *        + 0.20 × 标签（共享的标签越少见越相关）+ 0.08 × 同一作者 + 0.07 × 全站热度 + 0.10（同一类型）
 * </pre>
 *
 * <p>各路先在本路内换成百分位（{@link Percentiles}），被多路同时召回的自然靠前。相似一路权重最高：
 * 「看了这个的人还看了」是业界相关推荐最可靠的信号。标题相近紧随其后、高于标签：看完第三话的人最想看的是第四话，
 * 同一首歌的另一个版本也一样，它们往往刚发、还没有共同观众；一部作品平均挂着近二十个标签，共享几个说明不了太多。
 * 刚发布、标题也不相近的作品靠标签一路兜住。</p>
 *
 * <p>打散只守一条：同一作者最多 {@value #MAX_PER_AUTHOR} 部。详情页本来就有作者卡片，
 * 相关推荐被他一个人占满就失去了意义；凑不满时才把多出来的按分数补在后面。</p>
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
