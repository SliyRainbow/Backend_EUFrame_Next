package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.content.application.query.ContentFeatures;
import com.eypasoft.euframe.content.application.query.TagStatistics;
import com.eypasoft.euframe.content.domain.model.ArticleType;

import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 从互动与表态推兴趣画像。每部作品的兴趣权重 = 他对它各次互动的权重之和（{@link SignalWeights}），
 * 标签、作者、类型按这些权重累计。
 *
 * <p><b>标签为什么按提升度挑</b>：本站标签混着形式、来源、年份（「搬运」「Safe」「2D」「2023」）和真正的兴趣
 * （角色、题材）。只按累计量或 IDF 挑，前几名永远是这些人人都有的标签——开发库上实测，点赞最多的几位用户，
 * 纯 IDF 画像的前五全是「2D / 动画 / Safe / 搬运 / 年份」。提升度（他的占比 ÷ 全站占比）问的是「他是不是
 * 比一般人更偏爱这个」，这类标签自然落选。</p>
 *
 * <p><b>他自己的表态优先于推断</b>：屏蔽（或在兴趣管理里删掉）的标签不当兴趣，即使行为上很偏爱；
 * 他选的兴趣一定进画像，权重不低于 {@value #DECLARED_TAG_WEIGHT}、也不低于行为画像里最强标签的一半——
 * 新用户靠它冷启动，老用户选了也看得出效果。两者冲突时屏蔽为准（重新选上会先解除屏蔽，见 InterestService）。</p>
 */
public final class InterestProfileBuilder {
    /** 推断出的兴趣标签至多这么多个；他选的另算（至多 ManageInterestsUseCase.MAX_DECLARED 个）。 */
    static final int MAX_TAGS = 30;
    static final int MAX_AUTHORS = 20;
    static final int MAX_SEEDS = 30;
    /** 贝叶斯平滑的先验强度：互动越少，占比越往全站分布收缩。 */
    static final double PRIOR_STRENGTH = 5.0;
    /** 比全站常见 1.5 倍以上才算兴趣。 */
    static final double MIN_LIFT = 1.5;
    /** 全站出现不到 3 部的标签太偶然，不参与画像。 */
    static final int MIN_DOCUMENT_FREQUENCY = 3;
    /** 自己选的兴趣的底线权重：相当于点赞两部带这个标签的作品。 */
    static final double DECLARED_TAG_WEIGHT = 6.0;
    static final double DECLARED_SHARE_OF_STRONGEST = 0.5;

    /**
     * @param features 他互动过的作品里查看者现在看得到的那些；看不到的（下架、超出分级）不参与画像
     */
    public InterestProfile build(UserSignals signals, Map<Long, ContentFeatures> features,
                                 TagStatistics statistics, Instant now) {
        Map<Long, Double> articleWeights = new HashMap<>();
        for (Interaction interaction : signals.interactions()) {
            if (!features.containsKey(interaction.articleId())) continue;
            articleWeights.merge(interaction.articleId(), SignalWeights.of(interaction, now), Double::sum);
        }
        double total = articleWeights.values().stream().mapToDouble(Double::doubleValue).sum();
        Set<Long> muted = signals.feedback().mutedTagIds();

        Map<Long, Double> tagMass = new HashMap<>();
        Map<Long, Double> authorMass = new HashMap<>();
        Map<ArticleType, Double> typeMass = new EnumMap<>(ArticleType.class);
        articleWeights.forEach((articleId, weight) -> {
            ContentFeatures work = features.get(articleId);
            work.tagIds().forEach(tagId -> tagMass.merge(tagId, weight, Double::sum));
            authorMass.merge(work.authorId(), weight, Double::sum);
            typeMass.merge(work.type(), weight, Double::sum);
        });

        Map<Long, Double> inferred = total > 0 ? interestTags(tagMass, total, statistics) : new HashMap<>();
        inferred.keySet().removeAll(muted);
        // 先截推断的前 MAX_TAGS 个再加他选的：选的兴趣一定进画像，不会被行为上更强的标签挤出去
        Map<Long, Double> tags = top(inferred, MAX_TAGS);
        addDeclared(tags, signals.declaredTagIds(), muted);
        return new InterestProfile(
                tags,
                total > 0 ? top(shares(authorMass, total), MAX_AUTHORS) : Map.of(),
                total > 0 ? shares(typeMass, total) : Map.of(),
                top(articleWeights, MAX_SEEDS),
                muted);
    }

    /**
     * <pre>
     *   p₀ = df / N                        全站占比
     *   p  = (c + m·p₀) / (n + m)          他的占比（平滑后）
     *   提升度 = p / p₀；权重 = c × ln(提升度)
     * </pre>
     * c 是他在这个标签上的互动量，n 是他的总互动量。乘 c 是要「偏爱得明显」之外还「有足够的互动撑着」。
     */
    private static Map<Long, Double> interestTags(Map<Long, Double> tagMass, double total, TagStatistics statistics) {
        Map<Long, Double> weights = new HashMap<>();
        if (statistics.corpusSize() <= 0) return weights;
        tagMass.forEach((tagId, mass) -> {
            int documentFrequency = statistics.frequencyOf(tagId);
            if (documentFrequency < MIN_DOCUMENT_FREQUENCY) return;
            double base = (double) documentFrequency / statistics.corpusSize();
            double lift = (mass + PRIOR_STRENGTH * base) / (total + PRIOR_STRENGTH) / base;
            if (lift >= MIN_LIFT) weights.put(tagId, mass * Math.log(lift));
        });
        return weights;
    }

    private static void addDeclared(Map<Long, Double> tags, Set<Long> declared, Set<Long> muted) {
        if (declared.isEmpty()) return;
        double strongest = tags.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        double weight = Math.max(DECLARED_TAG_WEIGHT, DECLARED_SHARE_OF_STRONGEST * strongest);
        for (long tagId : declared) {
            if (!muted.contains(tagId)) tags.merge(tagId, weight, Double::sum);
        }
    }

    private static <K> Map<K, Double> shares(Map<K, Double> mass, double total) {
        Map<K, Double> shares = new HashMap<>();
        mass.forEach((key, value) -> shares.put(key, value / total));
        return shares;
    }

    /** 权重最高的 limit 项；同分按键排，结果与 HashMap 的遍历顺序无关。 */
    private static <K extends Comparable<K>> Map<K, Double> top(Map<K, Double> weights, int limit) {
        Map<K, Double> kept = new LinkedHashMap<>();
        weights.entrySet().stream()
                .sorted(Map.Entry.<K, Double>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(limit)
                .forEach(entry -> kept.put(entry.getKey(), entry.getValue()));
        return kept;
    }
}
