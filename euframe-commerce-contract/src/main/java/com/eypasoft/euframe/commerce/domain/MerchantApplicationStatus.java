package com.eypasoft.euframe.commerce.domain;

/**
 * 入驻申请的生命周期。
 *
 * <p>放在契约模块：管理后台（BFF）要按状态筛选审核队列，必须能引用同一套取值，
 * 否则两边各写一份字符串常量迟早对不上。</p>
 *
 * <p>取值与 {@code commerce.merchant_application.status} 的 CHECK 约束一一对应，
 * 增删务必同步迁移，否则写入会在数据库层报约束冲突而不是业务异常。</p>
 */
public enum MerchantApplicationStatus {

    /** 已提交，等待人工审核。同一申请人同时只允许存在一条。 */
    PENDING,

    /** 审核通过，已开出商户主体。 */
    APPROVED,

    /** 审核驳回，申请人可以修改后重新提交。 */
    REJECTED,

    /** 申请人在审核前主动撤回。 */
    WITHDRAWN;

    /** 是否为已结束的状态：终态不再参与审核队列，也不能再被审核。 */
    public boolean isTerminal() {
        return this != PENDING;
    }
}
