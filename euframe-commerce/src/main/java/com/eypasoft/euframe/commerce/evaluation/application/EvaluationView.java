package com.eypasoft.euframe.commerce.evaluation.application;

import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;

/**
 * 评价的展示视图：评价本身，加上展示时才需要、分别来自别处的关联摘要。
 *
 * <p><strong>匿名在这里就处理掉</strong>：公开视图与商户视图里，匿名评价与系统默认好评的 {@code author} 为 null——
 * 服务端根本不下发作者，而不是下发了再让前端藏起来。只有平台处置视图会带上作者与处置人展示名。</p>
 */
public record EvaluationView(
        ProductEvaluation evaluation,
        EvaluationAuthor author,
        String skuName,
        String productTitle,
        String productCoverUrl,
        String hiddenByName
) {
    public EvaluationView(
            ProductEvaluation evaluation,
            EvaluationAuthor author,
            String skuName,
            String productTitle
    ) {
        this(evaluation, author, skuName, productTitle, null, null);
    }
}
