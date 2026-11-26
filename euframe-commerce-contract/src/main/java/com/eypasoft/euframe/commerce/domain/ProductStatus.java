package com.eypasoft.euframe.commerce.domain;

/**
 * 商品上架的生命周期。
 *
 * <p>放在契约模块：管理后台要按状态筛选审核队列与处置队列，必须与 commerce 引用同一套取值。</p>
 *
 * <p>取值与 {@code commerce.product.status} 的 CHECK 约束一一对应，增删务必同步迁移。</p>
 *
 * <p><strong>下架分成两个状态而不是一个状态加标记位</strong>：{@link #DELISTED} 是商户自行下架，
 * 商户可以自己再上架；{@link #SUSPENDED} 是平台强制下架，商户不能自行恢复。二者的区别不是
 * "谁点的"，而是"商户能不能撤销"。做成标记位就要求每一处重新上架的代码都记得读那个标记，
 * 漏掉一处商户就能绕过平台处置；做成独立状态则由状态机本身保证。</p>
 */
public enum ProductStatus {

    /** 商户编辑中，仅商户自己可见。 */
    DRAFT,

    /** 商户已提交，等待管理员审核。仅在 {@code mall_policy.requireProductReview} 打开时产生。 */
    IN_REVIEW,

    /** 在售。 */
    LISTED,

    /** 管理员驳回，商户可以修改后重新提交。 */
    REJECTED,

    /** 商户自行下架，可自行重新上架。 */
    DELISTED,

    /** 管理员强制下架，商户不能自行恢复。 */
    SUSPENDED;

    /** 是否对买家可见并可下单。 */
    public boolean isPurchasable() {
        return this == LISTED;
    }

    /** 是否停在审核队列里等待管理员处置。 */
    public boolean awaitsReview() {
        return this == IN_REVIEW;
    }

    /**
     * 商户能否从当前状态自行发起上架。
     *
     * <p>{@link #SUSPENDED} 刻意不在其中——平台处置只能由管理员解除。</p>
     */
    public boolean merchantMayList() {
        return this == DRAFT || this == REJECTED || this == DELISTED;
    }

    /**
     * 判断商户是否允许从当前状态物理删除商品。
     *
     * <p>在售商品须先下架，待审商品须等待审核结论，平台强制下架商品须保留处置留痕不可由商户删除。</p>
     */
    public boolean merchantMayDelete() {
        return this == DRAFT || this == REJECTED || this == DELISTED;
    }

    /** 该状态是否由管理员处置产生：这类状态必须留下审核人、时间与理由。 */
    public boolean isPlatformDecision() {
        return this == REJECTED || this == SUSPENDED;
    }
}
