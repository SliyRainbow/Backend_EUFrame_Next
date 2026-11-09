package com.eypasoft.euframe.commerce.payment.domain;

/**
 * 充值单的状态。
 *
 * <p>比订单支付尝试（{@link PaymentAttemptStatus}）简单：充值单不挂在会被取消或另行付清的订单上，
 * 退款或关闭后不再受理补单，避免已经终结的充值再次增加余额。</p>
 */
public enum WalletRechargeStatus {

    /** 已发出支付链接，等用户付款。 */
    CREATED,

    /** 通道收到钱，已记入钱包余额。 */
    PAID,

    REFUNDED,

    CLOSED
}
