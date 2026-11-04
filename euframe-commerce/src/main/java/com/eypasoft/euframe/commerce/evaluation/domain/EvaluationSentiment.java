package com.eypasoft.euframe.commerce.evaluation.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 评价的好 / 中 / 差三档。
 *
 * <p>五星制下的划分：4–5 星好评、3 星中评、1–2 星差评——对称，也与主流平台的口径一致。
 * 划分<strong>只在这里定义一次</strong>：店面的筛选、汇总里的好评数、商户后台看到的统计
 * 都从这里取。各处各写一遍"≥4 算好评"，迟早有一处写成"≥3"。</p>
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
