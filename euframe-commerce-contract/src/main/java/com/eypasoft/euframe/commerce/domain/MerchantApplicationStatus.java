package com.eypasoft.euframe.commerce.domain;

/**
 * 商户入驻申请的生命周期，供申请用例和管理查询共用。
 *
 * <p>取值须与数据库状态约束保持一致，增删状态需配套迁移。</p>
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
