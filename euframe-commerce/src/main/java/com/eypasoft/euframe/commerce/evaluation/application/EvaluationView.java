package com.eypasoft.euframe.commerce.evaluation.application;

import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;

/**
 * 评价的展示视图：评价本身，加上展示时才需要、分别来自别处的三样东西。
 *
 * <p><strong>匿名在这里就处理掉</strong>：公开视图与商户视图里，匿名评价与系统默认好评的 {@code author} 为 null——
 * 服务端根本不下发作者，而不是下发了再让前端藏起来。前端能藏的东西，
 * 打开开发者工具就能看见。只有平台处置视图会带上作者（违规内容要追得到人）。</p>
 *
 * @param author       作者；匿名评价与系统默认好评（非平台视图）或账号已不存在时为 null
 * @param skuName      所购规格（订单行快照）；旧站导入的评价没有订单行，为 null
 * @param productTitle 评的是哪件商品；店面按商品取时不需要，为 null
 */
public record EvaluationView(ProductEvaluation evaluation, EvaluationAuthor author,
                             String skuName, String productTitle) {
}
