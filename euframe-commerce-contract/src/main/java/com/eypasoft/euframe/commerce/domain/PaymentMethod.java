package com.eypasoft.euframe.commerce.domain;

/**
 * 订单是用什么付清的。
 *
 * <p>一张订单只用一种方式付清：积分、余额，或现金通道（易支付）。退款按它原路退回——
 * 积分退回积分、余额退回余额、现金走通道退款，所以它必须在付款那一刻就落在订单上，
 * 而不是事后从钱包流水与支付尝试里反推。</p>
 *
 * <p>与 {@code commerce.shop_order.payment_method} 的 CHECK 约束一一对应；未付款的订单没有这个值。</p>
 */
public enum PaymentMethod {

    /** 站内积分。 */
    POINTS,

    /** 站内余额。 */
    BALANCE,

    /** 现金通道（当前是易支付：支付宝 / 微信扫码）。 */
    CASH
}
