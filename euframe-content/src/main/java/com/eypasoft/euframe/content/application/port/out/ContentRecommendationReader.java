package com.eypasoft.euframe.content.application.port.out;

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
    Map<Long, ContentFeatures> features(Collection<Long> articleIds, ContentRating viewerRating);

    TagStatistics tagStatistics();

    List<ScoredContent> matchingTags(Map<Long, Double> tagWeights, ContentRating viewerRating,
                                     Collection<Long> excludedIds, int limit);

    List<ScoredContent> trending(ContentRating viewerRating, int limit);

    List<ScoredContent> publishedSince(Instant since, ContentRating viewerRating, int limit);

    List<ScoredContent> publishedByAuthorsSince(Collection<Long> authorIds, Instant since,
                                                ContentRating viewerRating, int limit);

    List<TitleMatch> similarTitles(Collection<Long> seedArticleIds, ContentRating viewerRating,
                                   Collection<Long> excludedIds, int perSeedLimit, double minSimilarity);

    Map<Long, String> bareTitles(Collection<Long> articleIds, ContentRating viewerRating);
}
