package com.eypasoft.euframe.commerce.evaluation.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 评价分档的统一规则：4 至 5 星为好评，3 星为中评，1 至 2 星为差评。
 * 店面筛选、评价汇总和商户统计复用本定义。
 */
public enum EvaluationSentiment {

    POSITIVE(4, 5),
    NEUTRAL(3, 3),
    NEGATIVE(1, 2);

    private final int minScore;
    private final int maxScore;

    EvaluationSentiment(int minScore, int maxScore) {
        this.minScore = minScore;
        this.maxScore = maxScore;
    }

    public static EvaluationSentiment of(int score) {
        for (EvaluationSentiment sentiment : values()) {
            if (score >= sentiment.minScore && score <= sentiment.maxScore) return sentiment;
        }
        throw new BusinessException(400, "commerce.evaluation.invalid_score", "评分必须在 1 到 5 星之间");
    }

    /** 这一档的最低星数（含），供存储层按区间查询。 */
    public int minScore() {
        return minScore;
    }

    /** 这一档的最高星数（含）。 */
    public int maxScore() {
        return maxScore;
    }
}
