package com.eypasoft.euframe.commerce.evaluation.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;

import java.time.Instant;
import java.util.List;

/**
 * 买家在自己订单上看到的评价。
 *
 * <p>比公开视图多两样只属于作者本人的东西：它挂在哪条订单行上（订单页据此给每一行显示
 * 「已评价」），以及它有没有被平台屏蔽、为什么。被屏蔽的买家有权知道原因——
 * 不告诉他，他只会以为评价"丢了"，然后来问客服。</p>
 *
 * @param systemDefault 这条是买家逾期未评时系统记下的默认好评
 * @param hiddenReason  平台屏蔽的理由；未屏蔽时为 null
 */
public record MyEvaluationResponse(
        long id,
        long orderLineId,
        int score,
        String content,
        List<String> imageUrls,
        boolean anonymous,
        boolean systemDefault,
        Instant createdAt,
        PublicEvaluationResponse.ReplyResponse reply,
        boolean hidden,
        String hiddenReason
) {

    public static MyEvaluationResponse of(ProductEvaluation evaluation) {
        ProductEvaluation.Hiding hiding = evaluation.hiding();
        return new MyEvaluationResponse(
                evaluation.id(),
                // 买家这条路径上的评价都来自订单；旧站导入的评价没有订单行，不会走到这里
                evaluation.orderLineId(),
                evaluation.score(),
                evaluation.content(),
                evaluation.images().urls(),
                evaluation.anonymous(),
                evaluation.systemDefault(),
                evaluation.createdAt(),
                PublicEvaluationResponse.ReplyResponse.of(evaluation.reply()),
                hiding != null,
                hiding == null ? null : hiding.reason());
    }
}
