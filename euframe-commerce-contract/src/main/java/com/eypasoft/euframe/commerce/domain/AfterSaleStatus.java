package com.eypasoft.euframe.commerce.domain;

/**
 * 售后单的状态。取值与 {@code ck_after_sale_status} 一一对应。
 *
 * <pre>
 * REQUESTED ──店主同意 / 48 小时未答复──▶ 仅退款：REFUNDING ──钱退回──▶ REFUNDED
 *     │                                    退货退款：AWAITING_RETURN ──买家寄回──▶ RETURN_SHIPPED
 *     │                                                                   ──店主确认收到 / 超时──▶ REFUNDING
 *     └──店主拒绝──▶ REJECTED ──买家申请平台介入──▶ ESCALATED ──平台同意──▶（同店主同意）
 *                       │                                    └──平台驳回──▶ CLOSED
 *                       └──期限内没申请介入──▶ CLOSED
 * 退款开始之前，买家都可以撤回（WITHDRAWN）；同意退货后买家逾期没寄回的，CLOSED。
 * </pre>
 *
 * <p>放在契约模块：管理后台要按状态列平台介入的待办，与 {@link OrderStatus} 同级。</p>
 */
public enum AfterSaleStatus {

    /** 买家已申请，等店主答复。 */
    REQUESTED,

    /** 店主拒绝了；买家可以在期限内申请平台介入。 */
    REJECTED,

    /** 买家申请了平台介入，等平台裁定。 */
    ESCALATED,

    /** 同意退货退款，等买家寄回。 */
    AWAITING_RETURN,

    /** 买家已寄回，等店主确认收到。 */
    RETURN_SHIPPED,

    /** 退款处理中：现金退款的结果要等通道答复，答复不明的要人工核对。 */
    REFUNDING,

    /** 钱已原路退回。终态。 */
    REFUNDED,

    /** 买家撤回。终态。 */
    WITHDRAWN,

    /** 关闭：被拒后没有申请介入、平台驳回，或买家逾期没寄回。终态。 */
    CLOSED;

    /** 还在进行中（一张订单同时至多一个，{@code uk_after_sale_order_open}）。 */
    public boolean isOpen() {
        return this != REFUNDED && this != WITHDRAWN && this != CLOSED;
    }
}
