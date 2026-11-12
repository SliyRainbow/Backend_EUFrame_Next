package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.content.application.port.in.ContentCandidateQuery;
import com.eypasoft.euframe.content.application.query.ScoredContent;
import com.eypasoft.euframe.content.application.query.TitleMatch;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.interaction.application.port.in.ArticleEngagementQuery;
import com.eypasoft.euframe.recommendation.engine.domain.AnchoredScore;
import com.eypasoft.euframe.recommendation.engine.domain.CandidatePool;
import com.eypasoft.euframe.recommendation.engine.domain.CoOccurrence;
import com.eypasoft.euframe.recommendation.engine.domain.InterestProfile;
import com.eypasoft.euframe.recommendation.engine.domain.ItemSimilarity;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.recommendation.engine.domain.SeedContributions;
import com.eypasoft.euframe.recommendation.engine.domain.UserSignals;
import com.eypasoft.euframe.recommendation.history.application.port.in.CoViewQuery;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 多路召回：六路各取一批候选合进一个池子，交给排序。每路的数量上限合计约 900，
 * 排序、重排都在内存里做。上限只约束应用内候选集合，底层 SQL 的扫描和排序成本
 * 仍取决于各通道的过滤条件、数据规模、索引及缓存命中。
 *
 * <p>「兴趣」「标题相近」两路在查询里就排除看过的作品：前者最像画像，后者的近邻多半是他看过的同一系列，
 * 不排除会被看过的占满。其它几路取回来再统一去掉。协同过滤的候选来自互动与浏览统计，不经可见性过滤，
 * 由流水线补特征时按查看者分级筛掉。</p>
 *
 * <p>协同过滤两份原料：共同点赞/评论，和共同浏览。浏览是更弱的信号（点开不等于喜欢），
 * 按 {@value #CO_VIEW_WEIGHT} 倍并进同一路。浏览历史刚开始积累，这个系数等数据多了用离线评估重定。</p>
 *
 * <p>相似、标题相近两路以他互动最强的那些作品为种子，按种子累计分数，记下贡献最多的那部（锚点），
 * 推荐理由要提到它。</p>
 */
@Component
public class CandidateRecall {
    static final int INTEREST_LIMIT = 200;
    static final int SIMILAR_PER_SEED = 50;
    static final int SIMILAR_LIMIT = 200;
    static final int TITLE_PER_SEED = 10;
    static final int TITLE_LIMIT = 100;
    static final int FOLLOWING_LIMIT = 100;
    static final int TRENDING_LIMIT = 200;
    static final int FRESH_LIMIT = 100;
    static final double CO_VIEW_WEIGHT = 0.5;
    static final Duration FOLLOWING_WINDOW = Duration.ofDays(30);
    static final Duration FRESH_WINDOW = Duration.ofDays(30);

    private final ContentCandidateQuery content;
    private final ArticleEngagementQuery engagements;
    private final CoViewQuery coViews;

    public CandidateRecall(ContentCandidateQuery content, ArticleEngagementQuery engagements, CoViewQuery coViews) {
        this.content = content;
        this.engagements = engagements;
        this.coViews = coViews;
    }

    public CandidatePool recall(UserSignals signals, InterestProfile profile, ContentRating rating, Instant now) {
        return recall(signals, profile, rating, now, ContentScope.ALL);
    }

    public CandidatePool recall(UserSignals signals, InterestProfile profile, ContentRating rating, Instant now, ContentScope scope) {
        CandidatePool pool = new CandidatePool();
        Set<Long> excluded = signals.excludedArticleIds();
        if (!profile.tagWeights().isEmpty()) {
            addAll(pool, RecallChannel.INTEREST,
                    content.matchingTags(profile.tagWeights(), rating, excluded, INTEREST_LIMIT, scope));
        }
        if (!profile.seedWeights().isEmpty()) {
            addStrongest(pool, RecallChannel.SIMILAR, similarTo(profile.seedWeights(), signals.userId()),
                    excluded, SIMILAR_LIMIT);
            addStrongest(pool, RecallChannel.TITLE, titleRelated(profile.seedWeights(), rating, excluded, scope),
                    excluded, TITLE_LIMIT);
        }
        if (!signals.followedAuthorIds().isEmpty()) {
            addAll(pool, RecallChannel.FOLLOWING, content.publishedByAuthorsSince(
                    signals.followedAuthorIds(), now.minus(FOLLOWING_WINDOW), rating, FOLLOWING_LIMIT, scope));
        }
        addAll(pool, RecallChannel.TRENDING, content.trending(rating, TRENDING_LIMIT, scope));
        addAll(pool, RecallChannel.FRESH, content.publishedSince(now.minus(FRESH_WINDOW), rating, FRESH_LIMIT, scope));
        pool.removeAll(excluded);
        return pool;
    }

    /** 和种子作品相似的作品：共同互动一份，共同浏览打折后加上。viewerId 本人的记录不算。 */
    Map<Long, AnchoredScore> similarTo(Map<Long, Double> seedWeights, long viewerId) {
        SeedContributions contributions = new SeedContributions();
        ItemSimilarity.accumulate(coEngaged(seedWeights.keySet(), viewerId), seedWeights, 1, contributions);
        ItemSimilarity.accumulate(coViewed(seedWeights.keySet(), viewerId), seedWeights, CO_VIEW_WEIGHT, contributions);
        return contributions.scores();
    }

    /** 标题与种子作品相近的作品：种子权重 × 标题相似度，按种子累计。 */
    private Map<Long, AnchoredScore> titleRelated(Map<Long, Double> seedWeights, ContentRating rating,
                                                  Collection<Long> excludedIds, ContentScope scope) {
        SeedContributions contributions = new SeedContributions();
        for (TitleMatch match : content.similarTitles(seedWeights.keySet(), rating, excludedIds, TITLE_PER_SEED, scope)) {
            Double seedWeight = seedWeights.get(match.seedArticleId());
            if (seedWeight != null) {
                contributions.add(match.articleId(), match.seedArticleId(), seedWeight * match.similarity());
            }
        }
        return contributions.scores();
    }

    private List<CoOccurrence> coEngaged(Collection<Long> seeds, long viewerId) {
        return engagements.coEngagements(seeds, viewerId, SIMILAR_PER_SEED).stream()
                .map(co -> new CoOccurrence(co.seedArticleId(), co.articleId(),
                        co.sharedEngagers(), co.seedEngagers(), co.articleEngagers()))
                .toList();
    }

    private List<CoOccurrence> coViewed(Collection<Long> seeds, long viewerId) {
        return coViews.coViews(seeds, viewerId, SIMILAR_PER_SEED).stream()
                .map(co -> new CoOccurrence(co.seedArticleId(), co.articleId(),
                        co.sharedViewers(), co.seedViewers(), co.articleViewers()))
                .toList();
    }

    private static void addAll(CandidatePool pool, RecallChannel channel, Collection<ScoredContent> candidates) {
        candidates.forEach(candidate -> pool.add(channel, candidate.articleId(), candidate.score()));
    }

    /** 本路分数最高的 limit 部（同分 id 小的在前），不含不再推给他的。 */
    private static void addStrongest(CandidatePool pool, RecallChannel channel, Map<Long, AnchoredScore> scores,
                                     Set<Long> excluded, int limit) {
        scores.entrySet().stream()
                .filter(entry -> !excluded.contains(entry.getKey()))
                .sorted(Comparator.comparingDouble((Map.Entry<Long, AnchoredScore> entry) -> entry.getValue().score())
                        .reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(limit)
                .forEach(entry -> pool.add(channel, entry.getKey(), entry.getValue()));
    }
}
