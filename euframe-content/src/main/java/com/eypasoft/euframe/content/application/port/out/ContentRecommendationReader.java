package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.content.application.query.ContentFeatures;
import com.eypasoft.euframe.content.application.query.ScoredContent;
import com.eypasoft.euframe.content.application.query.TagStatistics;
import com.eypasoft.euframe.content.application.query.TitleMatch;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** 推荐所需的只读查询：作品特征、标签分布、各路候选。参数已由应用服务校验、截断。 */
public interface ContentRecommendationReader {
    default Map<Long, ContentFeatures> features(Collection<Long> articleIds, ContentRating viewerRating) {
        return features(articleIds, viewerRating, ContentScope.ALL);
    }

    Map<Long, ContentFeatures> features(Collection<Long> articleIds, ContentRating viewerRating, ContentScope scope);

    TagStatistics tagStatistics();

    default List<ScoredContent> matchingTags(Map<Long, Double> tagWeights, ContentRating viewerRating,
                                     Collection<Long> excludedIds, int limit) {
        return matchingTags(tagWeights, viewerRating, excludedIds, limit, ContentScope.ALL);
    }

    List<ScoredContent> matchingTags(Map<Long, Double> tagWeights, ContentRating viewerRating,
                                     Collection<Long> excludedIds, int limit, ContentScope scope);

    default List<ScoredContent> trending(ContentRating viewerRating, int limit) {
        return trending(viewerRating, limit, ContentScope.ALL);
    }

    List<ScoredContent> trending(ContentRating viewerRating, int limit, ContentScope scope);

    List<ScoredContent> discover(ContentRating viewerRating, Collection<Long> excludedIds,
                                 long seed, int limit, ContentScope scope);

    default List<ScoredContent> publishedSince(Instant since, ContentRating viewerRating, int limit) {
        return publishedSince(since, viewerRating, limit, ContentScope.ALL);
    }

    List<ScoredContent> publishedSince(Instant since, ContentRating viewerRating, int limit, ContentScope scope);

    default List<ScoredContent> publishedByAuthorsSince(Collection<Long> authorIds, Instant since,
                                                ContentRating viewerRating, int limit) {
        return publishedByAuthorsSince(authorIds, since, viewerRating, limit, ContentScope.ALL);
    }

    List<ScoredContent> publishedByAuthorsSince(Collection<Long> authorIds, Instant since,
                                                ContentRating viewerRating, int limit, ContentScope scope);

    default List<TitleMatch> similarTitles(Collection<Long> seedArticleIds, ContentRating viewerRating,
                                   Collection<Long> excludedIds, int perSeedLimit, double minSimilarity) {
        return similarTitles(seedArticleIds, viewerRating, excludedIds, perSeedLimit, minSimilarity, ContentScope.ALL);
    }

    List<TitleMatch> similarTitles(Collection<Long> seedArticleIds, ContentRating viewerRating,
                                   Collection<Long> excludedIds, int perSeedLimit, double minSimilarity, ContentScope scope);

    Map<Long, String> bareTitles(Collection<Long> articleIds, ContentRating viewerRating);
}
