package com.eypasoft.euframe.commerce.domain;

/**
 * 店铺提现的状态。取值与 {@code ck_merchant_withdrawal_status} 一一对应。
 *
 * <pre>
 * REQUESTED ──平台取收款账户、开始打款──▶ PROCESSING ──登记打款流水号──▶ PAID
 *     │                                      └──驳回（写明原因）──▶ REJECTED
 *     ├──平台驳回（写明原因）──▶ REJECTED
 *     └──店主撤回──▶ CANCELLED
 * </pre>
 *
 * <p>REQUESTED、PROCESSING 与 PAID 占着可提现余额；驳回与撤回的钱回到可提现。</p>
 */
public enum WithdrawalStatus {

    /** 店主已申请，排队等平台打款；这时店主还能撤回。一家店同时至多一笔待处理。 */
    REQUESTED,

    /**
     * 平台管理员取了收款账户、正在人工转账：店主不能再撤回，只有这位管理员能登记打款或驳回。
     * 转账要几分钟，没有这一步，店主在这期间撤回再重新申请，同一笔钱会被打两次。
     */
    PROCESSING,

    /** 平台已打款。终态。 */
    PAID,

    /** 平台驳回，钱回到可提现。终态。 */
    REJECTED,

    /** 店主撤回，钱回到可提现。终态。 */
    CANCELLED
}
