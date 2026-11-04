package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.content.domain.model.ArticleType;

/**
 * 排好分的候选；作者与类型给重排打散用。
 *
 * @param exploration 只被热门、新作这类画像之外的路召回（见 {@link RecallChannel#isExploration()}）
 * @param reason      推荐理由（见 {@link RecommendationReason}）
 */
public record RankedCandidate(long articleId, long authorId, ArticleType type, double score, boolean exploration,
                              RecommendationReason reason) {

    public RecommendedArticle toRecommendation() {
        return new RecommendedArticle(articleId, reason);
    }
}
