package com.eypasoft.euframe.recommendation.engine.domain;

import java.util.Objects;

/** 推荐流水线的一条结果：推荐哪部，为什么。 */
public record RecommendedArticle(long articleId, RecommendationReason reason) {

    public RecommendedArticle {
        Objects.requireNonNull(reason, "reason");
    }
}
