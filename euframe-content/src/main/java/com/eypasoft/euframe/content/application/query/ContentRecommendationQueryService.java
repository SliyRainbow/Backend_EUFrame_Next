package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.TitleMatch;

import com.eypasoft.euframe.content.api.query.TagStatistics;

import com.eypasoft.euframe.content.api.query.ScoredContent;

import com.eypasoft.euframe.content.api.query.ContentScope;

import com.eypasoft.euframe.content.api.query.ContentFeatures;

import com.eypasoft.euframe.content.api.ContentCandidateQuery;
import com.eypasoft.euframe.content.api.ContentFeatureQuery;
import com.eypasoft.euframe.content.application.port.out.ContentRecommendationReader;
import com.eypasoft.euframe.content.api.model.ContentRating;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 推荐引擎的内容侧原料：作品特征、标签分布、各路候选。只做参数校验与截断，查询口径在读取适配器里。
 *
 * <p>各路候选与特征按查看者画像或排除集合变化，不进缓存；全站公开作品的标签分布（{@link #tagStatistics()}）
 * 与查看者无关，按 5-10 分钟 TTL 缓存在 {@code content-tag-statistics} 中供各推荐入口复用。</p>
 */
@Service
public class ContentRecommendationQueryService implements ContentFeatureQuery, ContentCandidateQuery {
    private final ContentRecommendationReader reader;

    public ContentRecommendationQueryService(ContentRecommendationReader reader) {
        this.reader = reader;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, ContentFeatures> features(Collection<Long> articleIds, ContentRating viewerRating) {
        return features(articleIds, viewerRating, ContentScope.ALL);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, ContentFeatures> features(Collection<Long> articleIds, ContentRating viewerRating, ContentScope scope) {
        List<Long> ids = distinct(articleIds, ContentFeatureQuery.MAX_IDS);
        return ids.isEmpty() ? Map.of() : reader.features(ids, viewerRating, scope);
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(cacheNames = "content-tag-statistics", key = "'global'", sync = true)
    public TagStatistics tagStatistics() {
        return reader.tagStatistics();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ScoredContent> matchingTags(Map<Long, Double> tagWeights, ContentRating viewerRating,
                                            Collection<Long> excludedIds, int limit, ContentScope scope) {
        if (tagWeights == null || tagWeights.isEmpty() || limit <= 0) return List.of();
        Map<Long, Double> positive = new LinkedHashMap<>();
        tagWeights.forEach((tagId, weight) -> {
            if (tagId != null && weight != null && weight > 0 && Double.isFinite(weight)) positive.put(tagId, weight);
        });
        if (positive.isEmpty()) return List.of();
        return reader.matchingTags(positive, viewerRating, distinct(excludedIds, ContentCandidateQuery.MAX_IDS), bounded(limit), scope);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ScoredContent> trending(ContentRating viewerRating, int limit, ContentScope scope) {
        return limit <= 0 ? List.of() : reader.trending(viewerRating, bounded(limit), scope);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ScoredContent> discover(ContentRating viewerRating, Collection<Long> excludedIds,
                                        long seed, int limit, ContentScope scope) {
        if (seed <= 0) throw new IllegalArgumentException("Discovery seed must be positive");
        return limit <= 0 ? List.of()
                : reader.discover(viewerRating, distinct(excludedIds, ContentCandidateQuery.MAX_IDS), seed, bounded(limit), scope);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ScoredContent> publishedSince(Instant since, ContentRating viewerRating, int limit, ContentScope scope) {
        Objects.requireNonNull(since, "since");
        return limit <= 0 ? List.of() : reader.publishedSince(since, viewerRating, bounded(limit), scope);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ScoredContent> publishedByAuthorsSince(Collection<Long> authorIds, Instant since,
                                                       ContentRating viewerRating, int limit, ContentScope scope) {
        Objects.requireNonNull(since, "since");
        List<Long> authors = distinct(authorIds, ContentCandidateQuery.MAX_IDS);
        if (authors.isEmpty() || limit <= 0) return List.of();
        return reader.publishedByAuthorsSince(authors, since, viewerRating, bounded(limit), scope);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TitleMatch> similarTitles(Collection<Long> seedArticleIds, ContentRating viewerRating,
                                          Collection<Long> excludedIds, int perSeedLimit, ContentScope scope) {
        List<Long> seeds = distinct(seedArticleIds, ContentCandidateQuery.MAX_TITLE_SEEDS);
        if (seeds.isEmpty() || perSeedLimit <= 0) return List.of();
        return reader.similarTitles(seeds, viewerRating, distinct(excludedIds, ContentCandidateQuery.MAX_IDS),
                bounded(perSeedLimit), ContentCandidateQuery.MIN_TITLE_SIMILARITY, scope);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, String> bareTitles(Collection<Long> articleIds, ContentRating viewerRating) {
        List<Long> ids = distinct(articleIds, ContentFeatureQuery.MAX_IDS);
        return ids.isEmpty() ? Map.of() : reader.bareTitles(ids, viewerRating);
    }

    private static int bounded(int limit) {
        return Math.min(limit, ContentCandidateQuery.MAX_LIMIT);
    }

    private static List<Long> distinct(Collection<Long> ids, int max) {
        if (ids == null || ids.isEmpty()) return List.of();
        return ids.stream().filter(Objects::nonNull).distinct().limit(max).toList();
    }
}
