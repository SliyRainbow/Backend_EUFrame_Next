package com.eypasoft.euframe.commerce.domain;

/**
 * 订单状态机。
 *
 * <p>迁移只允许经应用层走（Controller 不直改，每次迁移写 order_event 留痕）：
 * {@code PENDING_PAYMENT → PAID → SHIPPED → FULFILLED}，
 * 以及 {@code PENDING_PAYMENT → CANCELLED}。
 * PAID 之后不可取消——钱已经付了，要退走售后：店主同意（或平台裁定）后整单原路退回，
 * 订单从 PAID、SHIPPED 或 FULFILLED 进入 {@link #REFUNDED}。</p>
 *
 * <p>商户只卖实物，每张订单都要发货：商户登记运单后进 {@code SHIPPED}，
 * 买家确认收货（或超时自动确认）后进 {@code FULFILLED}。</p>
 *
 * <p>放在契约模块：商户后台与平台后台的订单视图也需要它，与 {@link ProductStatus} 同级。</p>
 */
public enum OrderStatus {

    /** 待支付。库存已扣，积分/现金尚未入账；超时未付会被系统取消并回补库存。 */
    PENDING_PAYMENT,

    /** 已支付，即商户后台的「待发货」。 */
    PAID,

    /** 已发货。承运商与运单号已登记；等买家确认收货（或超时自动确认）。 */
    SHIPPED,

    /** 已完成：买家已确认收货。 */
    FULFILLED,

    /** 已取消。仅可从待支付进入；库存已回补，cancel_reason 必有值。 */
    CANCELLED,

    /** 已退款：钱已整单原路退回。付过款（paid_at 仍在）；没发货就退的，库存已回补。终态。 */
    REFUNDED
}
