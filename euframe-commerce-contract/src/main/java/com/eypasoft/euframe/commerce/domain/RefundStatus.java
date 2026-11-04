package com.eypasoft.euframe.commerce.domain;

/**
 * 一笔退款的执行状态。取值与 {@code ck_refund_status} 一一对应。
 *
 * <p>积分与余额的退款在站内钱包里一步完成；现金退款要调支付通道，所以先落 PROCESSING 再调，
 * 调用结果不明的记 UNKNOWN——它不会被自动重试，只能人工到通道后台核对后改成 SUCCEEDED 或 FAILED。</p>
 */
public enum RefundStatus {

    /** 已记下、正在执行。 */
    PROCESSING,

    /** 钱已退回。终态。 */
    SUCCEEDED,

    /** 没退成，钱没动（通道明确拒绝，或人工核对后确认没退）。可以修好原因再发起一笔新的退款。 */
    FAILED,

    /** 不知道退没退成：只能人工核对。 */
    UNKNOWN
}
