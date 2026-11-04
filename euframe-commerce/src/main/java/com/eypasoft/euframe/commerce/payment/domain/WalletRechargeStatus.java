package com.eypasoft.euframe.commerce.payment.domain;

/**
 * 充值单的状态。
 *
 * <p>比订单支付尝试（{@link PaymentAttemptStatus}）简单：充值单不挂在会被取消或另行付清的订单上，
 * 钱到了就入账，没有「收到钱却不能入账」的情形，所以只有两态。</p>
 */
public enum WalletRechargeStatus {

    /** 已发出支付链接，等用户付款。 */
    CREATED,

    /** 通道收到钱，已记入钱包余额。 */
    PAID
}
