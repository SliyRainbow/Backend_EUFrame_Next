package com.eypasoft.euframe.commerce.evaluation.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.evaluation.application.EvaluationAuthor;
import com.eypasoft.euframe.commerce.evaluation.application.EvaluationView;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;

import java.time.Instant;
import java.util.List;

/**
 * 店面和商户工作台使用的公开评价响应。
 *
 * <p>匿名评价不披露作者，非匿名的系统默认好评照常返回买家昵称与头像；响应不包含订单行标识和平台屏蔽信息。</p>
 *
 * @param productTitle 商户后台列表用来标注"评的是哪件"；店面上为 null
 * @param sentiment    POSITIVE / NEUTRAL / NEGATIVE，由服务端按星数算好——分档规则只在后端定义
 * @param systemDefault 系统默认好评（买家逾期未评）：前端据此展示默认好评提示文案与标识
 * @param author       作者；匿名评价或账号已不存在时为 null
 * @param skuName      所购规格；从旧站导入的评价为 null
 * @param reply        商户回复；尚未回复时为 null
 */
public record PublicEvaluationResponse(
        long id,
        long productId,
        String productTitle,
        int score,
        String sentiment,
        String content,
        List<String> imageUrls,
        boolean anonymous,
        boolean systemDefault,
        AuthorResponse author,
        String skuName,
        Instant createdAt,
        ReplyResponse reply
) {

    public static PublicEvaluationResponse of(EvaluationView view) {
        ProductEvaluation evaluation = view.evaluation();
        return new PublicEvaluationResponse(
                evaluation.id(),
                evaluation.productId(),
                view.productTitle(),
                evaluation.score(),
                evaluation.sentiment().name(),
                evaluation.content(),
                evaluation.images().urls(),
                evaluation.anonymous(),
                evaluation.systemDefault(),
                AuthorResponse.of(view.author()),
                view.skuName(),
                evaluation.createdAt(),
                ReplyResponse.of(evaluation.reply()));
    }

    /** 评价作者的展示信息。 */
    public record AuthorResponse(long userId, String displayName, String avatar) {
        static AuthorResponse of(EvaluationAuthor author) {
            return author == null ? null : new AuthorResponse(author.userId(), author.displayName(), author.avatar());
        }
    }

    /** 商户的一次回复。 */
    public record ReplyResponse(String content, Instant repliedAt) {
        public static ReplyResponse of(ProductEvaluation.Reply reply) {
            return reply == null ? null : new ReplyResponse(reply.content(), reply.repliedAt());
        }
    }
}
