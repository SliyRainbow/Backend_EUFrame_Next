package com.eypasoft.euframe.commerce.domain;

/**
 * 退款中途的一步：售后单状态不变（一直是退款中），但退款本身有了进展。
 * 取值与 {@code ck_after_sale_event_refund_progress} 一一对应。
 */
public enum RefundProgress {

    /** 平台重新发起了退款（上一笔没退成）。 */
    RETRIED,

    /** 这一笔没退成：通道拒绝，或平台核对后确认没退。钱没有动，等平台处理。 */
    FAILED,

    /** 结果不明：通道没有给出确定答复，等平台到通道后台核对。绝不会自动再退一次。 */
    UNKNOWN
}
