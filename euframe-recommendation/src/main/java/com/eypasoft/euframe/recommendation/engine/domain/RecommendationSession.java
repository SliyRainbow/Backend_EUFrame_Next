package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 一次推荐会话：按某个种子排好的一串作品（连同各自的推荐理由），翻页就是在里面往后切。
 * 记下排的时候按的分级：分级变了（拿到或失去通行证）要重排，不能沿用。
 */
public record RecommendationSession(long seed, ContentRating rating, List<RecommendedArticle> articles, ContentScope scope, String batchId) {
    public RecommendationSession {
        Objects.requireNonNull(rating, "rating");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(batchId, "batchId");
        articles = List.copyOf(articles);
    }

    public RecommendationSession(long seed, ContentRating rating, List<RecommendedArticle> articles, ContentScope scope) {
        this(seed, rating, articles, scope, UUID.randomUUID().toString());
    }

    public RecommendationSession(long seed, ContentRating rating, List<RecommendedArticle> articles) {
        this(seed, rating, articles, ContentScope.ALL);
    }

    public boolean matches(long requestedSeed, ContentRating requestedRating, ContentScope requestedScope) {
        return matches(requestedSeed, requestedRating) && scope.equals(requestedScope);
    }

    public boolean matches(long requestedSeed, ContentRating requestedRating) {
        return seed == requestedSeed && rating == requestedRating;
    }
}
