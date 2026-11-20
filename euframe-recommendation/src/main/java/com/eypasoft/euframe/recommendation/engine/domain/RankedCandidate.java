package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.content.domain.model.ArticleType;

/**
 * 排好分的候选；作者与类型给重排打散用。
 *
 * @param exploration 只被热门、新作这类画像之外的路召回（见 {@link RecallChannel#isExploration()}）
 * @param discoveryPriority 目录探索的轮换优先级；零表示未进入本批目录抽样
 * @param familiar    是否已出现在用户的有效浏览或互动记录中，用于保留新发现的位置
 * @param reason      推荐理由（见 {@link RecommendationReason}）
 */
public record RankedCandidate(long articleId, long authorId, ArticleType type, double score, boolean exploration,
                              double discoveryPriority, boolean familiar, RecommendationReason reason) {

    public RankedCandidate(long articleId, long authorId, ArticleType type, double score, boolean exploration,
                           double discoveryPriority, RecommendationReason reason) {
        this(articleId, authorId, type, score, exploration, discoveryPriority, false, reason);
    }

    public RankedCandidate(long articleId, long authorId, ArticleType type, double score, boolean exploration,
                           RecommendationReason reason) {
        this(articleId, authorId, type, score, exploration, 0, false, reason);
    }

    public RecommendedArticle toRecommendation() {
        return new RecommendedArticle(articleId, reason);
    }
}
