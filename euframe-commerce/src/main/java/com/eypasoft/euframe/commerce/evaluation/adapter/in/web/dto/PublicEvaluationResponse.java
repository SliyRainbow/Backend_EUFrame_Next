package com.eypasoft.euframe.commerce.evaluation.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.evaluation.application.EvaluationAuthor;
import com.eypasoft.euframe.commerce.evaluation.application.EvaluationView;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;

import java.time.Instant;
import java.util.List;

/**
 * 公开可见的一条评价：店面与商户后台下发的是同一份。
 *
 * <p>刻意<strong>没有</strong>的字段：作者 id 在匿名时不下发（{@code author} 整体为 null）、
 * 订单行 id 不下发（它能被拿去关联订单）、屏蔽信息不下发（被屏蔽的评价根本不在公开列表里）。
 * 与平台视图分成两个类型而不是一个类型里挑字段填 null——
 * 同一个类型迟早有一个字段在错误的场合被下发出去。</p>
 *
 * @param productTitle 商户后台列表用来标注"评的是哪件"；店面上为 null
 * @param sentiment    POSITIVE / NEUTRAL / NEGATIVE，由服务端按星数算好——分档规则只在后端定义
 * @param systemDefault 系统默认好评（买家逾期未评）：前端据此显示"系统默认好评"，而不是当作买家的话
 * @param author       作者；匿名评价、系统默认好评或账号已不存在时为 null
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
