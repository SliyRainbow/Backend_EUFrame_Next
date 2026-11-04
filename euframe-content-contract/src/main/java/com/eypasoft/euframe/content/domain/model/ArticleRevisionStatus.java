package com.eypasoft.euframe.content.domain.model;

/**
 * 已发布作品的修订稿所处的状态。修订稿没有「已发布」：审核通过就替换线上内容，修订稿随之删除。
 */
public enum ArticleRevisionStatus {
    /** 作者还在改，读者看到的仍是线上版本 */
    DRAFT,
    /** 已提交，等审核员处理 */
    IN_REVIEW,
    /** 审核员驳回了这次修改，线上版本不变；作者可以接着改后重新提交，或放弃修订稿 */
    REJECTED
}
