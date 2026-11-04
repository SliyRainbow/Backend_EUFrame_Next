package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.ArticleType;

/**
 * 审核结论、下架、删除 → 作者的站内通知。
 *
 * <p>content 模块不依赖 message 模块，桥接实现放在组合根（euframe-server），与评论、论坛通知同一套做法：
 * 主事务提交后尽力投递，投递失败不影响审核本身。通知以系统身份发出，不暴露是哪位审核员处理的。</p>
 */
public interface ContentReviewNotificationPort {

    void publish(ReviewNotice notice);

    /**
     * @param title  通知里显示的作品标题：修订稿通过后是新标题
     * @param reason 审核员写给作者的原因；通过时为 null
     */
    record ReviewNotice(long authorId, long articleId, ArticleType articleType, String title, Outcome outcome,
                        String reason) { }

    enum Outcome {
        /** 作品审核通过、已发布 */
        APPROVED,
        /** 作品被驳回，改好后可重新提交 */
        REJECTED,
        /** 修订稿审核通过，线上内容已更新 */
        REVISION_APPROVED,
        /** 修订稿被驳回，线上版本不变 */
        REVISION_REJECTED,
        /** 已发布的作品被下架退回，改好后重新提交 */
        TAKEN_DOWN,
        /** 作品被删除 */
        DELETED
    }
}
