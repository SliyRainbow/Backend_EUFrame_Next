package com.eypasoft.euframe.commerce.payment.domain;

/**
 * 现金支付尝试的状态。
 *
 * <pre>
 * CREATED ──通道收款、订单仍待付──▶ PAID
 *    │  └──通道收款、订单已不能再付──▶ UNAPPLIED ──原路退回──▶ RETURNED
 *    └──不再主动核对（订单已付清/已取消，或链接太多被挤掉）──▶ CLOSED
 *                                     迟到的收款：订单仍待付 ▶ PAID，否则 ▶ UNAPPLIED
 * </pre>
 *
 * <p>「钱到了没有」与「钱有没有结清这张单」是两件事，所以收到钱的尝试分成两个终态：
 * PAID 结清了订单，UNAPPLIED 没有（到账时订单已经付过或取消了），必须原路退回。
 * 每张订单至多一笔 PAID（{@code uk_payment_attempt_order_paid}）；CREATED 可以有几笔（每次发起支付
 * 换一个单号），先收到钱的那笔结清订单，其余随即关闭；UNAPPLIED 不受约束——迟到的钱再多也记得下来。</p>
 */
public enum PaymentAttemptStatus {

    /** 已发出支付链接，等买家付款。 */
    CREATED,

    /** 通道收到钱，并据此结清了订单。 */
    PAID,

    /** 没收到钱就不再主动核对了：订单已付清或已取消，或链接开得太多被挤掉。之后仍可能收到迟到的付款。 */
    CLOSED,

    /** 通道收到了钱，但那时订单已经不能再付：钱没有入账，必须退回买家。 */
    UNAPPLIED,

    /** 没能入账的钱已原路退回买家。终态。 */
    RETURNED
}
