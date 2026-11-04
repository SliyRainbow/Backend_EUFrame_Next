package com.eypasoft.euframe.commerce.evaluation.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationSentiment;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationSummary;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 商品页顶部的评价汇总。
 *
 * <p>好 / 中 / 差三个计数由服务端算好下发，前端只负责拿它们除以总数画百分比——
 * 「几星算好评」只在后端的 {@link EvaluationSentiment} 定义一次。</p>
 *
 * @param averageScore 平均星数（一位小数）；没有评价时为 null，前端显示"暂无评价"而不是 0 分
 * @param systemDefaults 其中系统默认好评的条数（已计入 total 与 positive），前端据此注明"含 N 条默认好评"
 * @param countByScore   1–5 星各几条，五个键都在
 */
public record EvaluationSummaryResponse(
        long total,
        BigDecimal averageScore,
        long positive,
        long neutral,
        long negative,
        long withImages,
        long systemDefaults,
        Map<Integer, Long> countByScore
) {

    public static EvaluationSummaryResponse of(EvaluationSummary summary) {
        return new EvaluationSummaryResponse(
                summary.total(),
                summary.averageScore(),
                summary.countOf(EvaluationSentiment.POSITIVE),
                summary.countOf(EvaluationSentiment.NEUTRAL),
                summary.countOf(EvaluationSentiment.NEGATIVE),
                summary.withImages(),
                summary.systemDefaults(),
                summary.countByScore());
    }
}
