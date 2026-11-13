package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.content.application.port.in.ContentCandidateQuery;
import com.eypasoft.euframe.content.application.port.in.ContentFeatureQuery;
import com.eypasoft.euframe.content.application.query.ContentFeatures;
import com.eypasoft.euframe.content.application.query.ScoredContent;
import com.eypasoft.euframe.content.application.query.TagStatistics;
import com.eypasoft.euframe.content.application.query.TitleMatch;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.domain.AnchoredScore;
import com.eypasoft.euframe.recommendation.engine.domain.RelatedContentRanker;
import com.eypasoft.euframe.recommendation.engine.domain.RelatedContentRanker.Source;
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
import java.util.Set;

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
    private final RelatedContentRanker ranker = new RelatedContentRanker();

    public RelatedContentCandidates(ContentFeatureQuery contentFeatures, ContentCandidateQuery content,
                                    CandidateRecall recall) {
        this.contentFeatures = contentFeatures;
        this.content = content;
        this.recall = recall;
    }

    /** @return 排好的作品 id，至多 {@value #POOL} 个；这部作品本身看不到时为空 */
    @Cacheable(cacheNames = "recommendation-related",
            key = "#articleId + ':' + (#rating == null ? 'GENERAL' : #rating.name())", sync = true)
    public List<Long> rankedFor(long articleId, ContentRating rating) {
        ContentFeatures subject = contentFeatures.features(List.of(articleId), rating).get(articleId);
        if (subject == null) return new ArrayList<>();

        Map<Source, Map<Long, Double>> sources = new EnumMap<>(Source.class);
        sources.put(Source.SIMILAR, scoresOf(recall.similarTo(Map.of(articleId, 1.0), NO_VIEWER)));
        Map<Long, Double> tagWeights = distinctiveness(subject, contentFeatures.tagStatistics());
        if (!tagWeights.isEmpty()) {
            sources.put(Source.TAGS, scores(content.matchingTags(tagWeights, rating, List.of(articleId), TAG_LIMIT)));
        }
        sources.put(Source.TITLE, titleScores(content.similarTitles(List.of(articleId), rating, List.of(), TITLE_LIMIT)));
        sources.put(Source.SAME_AUTHOR, scores(content.publishedByAuthorsSince(
                List.of(subject.authorId()), Instant.EPOCH, rating, AUTHOR_LIMIT)));
        sources.put(Source.TRENDING, scores(content.trending(rating, TRENDING_LIMIT)));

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
