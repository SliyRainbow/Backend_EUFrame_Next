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
 * 汇总各推荐通道的有界候选集，并记录用于推荐理由的种子贡献。
 *
 * <p>兴趣和标题通道在查询阶段排除明确拒绝的作品；协同过滤候选补充特征时校验可见性及范围。
 * 共同浏览以 {@value #CO_VIEW_WEIGHT} 加权并入协同通道。候选数量上限不代表底层 SQL 扫描成本有界。</p>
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
    static final int DISCOVERY_LIMIT = 100;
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
        return recall(signals, profile, rating, now, scope, 1);
    }

    public CandidatePool recall(UserSignals signals, InterestProfile profile, ContentRating rating, Instant now,
                                 ContentScope scope, long seed) {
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
        addAll(pool, RecallChannel.DISCOVERY, content.discover(rating, excluded, seed, DISCOVERY_LIMIT, scope));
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
