package com.eypasoft.euframe.recommendation.engine.application.port.in;

import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.Objects;

/**
 * 推荐的查看者：由入站适配器从登录态解析好再传进来。
 *
 * @param userId        游客为 null
 * @param contentRating 分级上限（经 GetViewerContentRatingUseCase 解析）：召回、渲染都不越过它
 */
public record RecommendationViewer(Long userId, ContentRating contentRating) {
    public RecommendationViewer {
        Objects.requireNonNull(contentRating, "contentRating");
        if (userId != null && userId <= 0) throw new IllegalArgumentException("userId");
    }

    public static RecommendationViewer guest(ContentRating contentRating) {
        return new RecommendationViewer(null, contentRating);
    }

    public static RecommendationViewer member(long userId, ContentRating contentRating) {
        return new RecommendationViewer(userId, contentRating);
    }

    public boolean isGuest() {
        return userId == null;
    }
}
