package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.concurrent.ParallelReads;
import com.eypasoft.euframe.content.api.ContentCandidateQuery;
import com.eypasoft.euframe.content.api.ContentFeatureQuery;
import com.eypasoft.euframe.content.api.query.ContentFeatures;
import com.eypasoft.euframe.content.api.query.ScoredContent;
import com.eypasoft.euframe.content.api.query.TagStatistics;
import com.eypasoft.euframe.content.api.query.TitleMatch;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.domain.AnchoredScore;
import com.eypasoft.euframe.recommendation.engine.domain.RelatedContentRanker;
import com.eypasoft.euframe.recommendation.engine.domain.RelatedContentRanker.Source;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * 按作品和内容分级缓存相关推荐候选，使用 TTL 管理统计更新延迟。
 *
 * <p>个性化过滤由调用方执行。列表使用受缓存序列化支持的 ArrayList，
 * 避免不可变集合类型造成读取失败。</p>
 */
@Component
public class RelatedContentCandidates {
    /** 缓存的条数：够过滤掉不感兴趣的之后还能凑满一页。 */
    static final int POOL = 40;
    static final int TAG_LIMIT = 100;
    static final int TITLE_LIMIT = 20;
    static final int AUTHOR_LIMIT = 20;
    static final int TRENDING_LIMIT = 50;
    /** 标签一路只用出现过至少两部作品的标签：只有它自己挂着的标签找不到任何「相关」。 */
    static final int MIN_TAG_FREQUENCY = 2;
    /** 相似一路不排除任何人：没有查看者，统计的是全站的看客。 */
    private static final long NO_VIEWER = 0;

    private final ContentFeatureQuery contentFeatures;
    private final ContentCandidateQuery content;
    private final CandidateRecall recall;
    private final Executor executor;
    private final RelatedContentRanker ranker = new RelatedContentRanker();

    public RelatedContentCandidates(ContentFeatureQuery contentFeatures, ContentCandidateQuery content,
                                    CandidateRecall recall) {
        this(contentFeatures, content, recall, Runnable::run);
    }

    @Autowired
    public RelatedContentCandidates(ContentFeatureQuery contentFeatures, ContentCandidateQuery content,
                                    CandidateRecall recall,
                                    @Qualifier(RecommendationReadExecutorConfig.BEAN_NAME) Executor executor) {
        this.contentFeatures = contentFeatures;
        this.content = content;
        this.recall = recall;
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /** @return 排好的作品 id，至多 {@value #POOL} 个；这部作品本身看不到时为空 */
    @Cacheable(cacheNames = "recommendation-related",
            key = "#articleId + ':' + (#rating == null ? 'GENERAL' : #rating.name())", sync = true)
    public List<Long> rankedFor(long articleId, ContentRating rating) {
        ContentFeatures subject = contentFeatures.features(List.of(articleId), rating).get(articleId);
        if (subject == null) return new ArrayList<>();

        CompletableFuture<Map<Long, AnchoredScore>> similarFuture =
                recall.similarToAsync(Map.of(articleId, 1.0), NO_VIEWER);
        CompletableFuture<Map<Long, Double>> tagsFuture = ParallelReads.supply(() -> {
            Map<Long, Double> tagWeights = distinctiveness(subject, contentFeatures.tagStatistics());
            return tagWeights.isEmpty() ? null
                    : scores(content.matchingTags(tagWeights, rating, List.of(articleId), TAG_LIMIT));
        }, executor);
        CompletableFuture<List<TitleMatch>> titleFuture = ParallelReads.supply(
                () -> content.similarTitles(List.of(articleId), rating, List.of(), TITLE_LIMIT), executor);
        CompletableFuture<List<ScoredContent>> authorFuture = ParallelReads.supply(
                () -> content.publishedByAuthorsSince(List.of(subject.authorId()), Instant.EPOCH, rating, AUTHOR_LIMIT),
                executor);
        CompletableFuture<List<ScoredContent>> trendingFuture = ParallelReads.supply(
                () -> content.trending(rating, TRENDING_LIMIT), executor);

        ParallelReads.awaitAll(similarFuture, tagsFuture, titleFuture, authorFuture, trendingFuture);

        Map<Source, Map<Long, Double>> sources = new EnumMap<>(Source.class);
        sources.put(Source.SIMILAR, scoresOf(similarFuture.join()));
        Map<Long, Double> tagScores = tagsFuture.join();
        if (tagScores != null) {
            sources.put(Source.TAGS, tagScores);
        }
        sources.put(Source.TITLE, titleScores(titleFuture.join()));
        sources.put(Source.SAME_AUTHOR, scores(authorFuture.join()));
        sources.put(Source.TRENDING, scores(trendingFuture.join()));

        Set<Long> candidateIds = new HashSet<>();
        sources.values().forEach(scores -> candidateIds.addAll(scores.keySet()));
        candidateIds.remove(articleId);
        if (candidateIds.isEmpty()) return new ArrayList<>();
        return new ArrayList<>(ranker.rank(subject, sources, contentFeatures.features(candidateIds, rating), POOL));
    }

    /** 标签权重 = IDF（ln(N / df)）：共享一个人人都有的标签说明不了什么，共享一个少见的才说明相关。 */
    private static Map<Long, Double> distinctiveness(ContentFeatures subject, TagStatistics statistics) {
        Map<Long, Double> weights = new HashMap<>();
        if (statistics.corpusSize() <= 0) return weights;
        for (long tagId : subject.tagIds()) {
            int frequency = statistics.frequencyOf(tagId);
            if (frequency >= MIN_TAG_FREQUENCY) weights.put(tagId, Math.log((double) statistics.corpusSize() / frequency));
        }
        weights.values().removeIf(weight -> weight <= 0);
        return weights;
    }

    private static Map<Long, Double> scoresOf(Map<Long, AnchoredScore> anchored) {
        Map<Long, Double> scores = new HashMap<>();
        anchored.forEach((candidateId, score) -> scores.put(candidateId, score.score()));
        return scores;
    }

    private static Map<Long, Double> titleScores(Collection<TitleMatch> matches) {
        Map<Long, Double> scores = new HashMap<>();
        matches.forEach(match -> scores.merge(match.articleId(), match.similarity(), Math::max));
        return scores;
    }

    private static Map<Long, Double> scores(Collection<ScoredContent> candidates) {
        Map<Long, Double> scores = new HashMap<>();
        candidates.forEach(candidate -> scores.merge(candidate.articleId(), candidate.score(), Math::max));
        return scores;
    }
}
