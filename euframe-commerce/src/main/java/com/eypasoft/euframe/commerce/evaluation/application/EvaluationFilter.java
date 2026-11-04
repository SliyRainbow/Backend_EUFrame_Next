package com.eypasoft.euframe.commerce.evaluation.application;

import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationSentiment;

/**
 * 店面评价列表的筛选。取值与前端的筛选 chip 一一对应，两处必须同步改。
 *
 * <p>好 / 中 / 差三档不在这里重新定义星级区间，而是指向 {@link EvaluationSentiment}：
 * 分档规则只有一处。</p>
 */
public enum EvaluationFilter {

    ALL(null),
    /** 带晒图的：买家最想看的往往就是这一类。 */
    WITH_IMAGES(null),
    POSITIVE(EvaluationSentiment.POSITIVE),
    NEUTRAL(EvaluationSentiment.NEUTRAL),
    NEGATIVE(EvaluationSentiment.NEGATIVE);

    private final EvaluationSentiment sentiment;

    EvaluationFilter(EvaluationSentiment sentiment) {
        this.sentiment = sentiment;
    }

    /** 按星级筛时对应的分档；{@link #ALL} 与 {@link #WITH_IMAGES} 不按星级筛，为 null。 */
    public EvaluationSentiment sentiment() {
        return sentiment;
    }
}
