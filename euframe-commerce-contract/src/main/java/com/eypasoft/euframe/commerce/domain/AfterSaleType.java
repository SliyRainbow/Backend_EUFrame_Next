package com.eypasoft.euframe.commerce.domain;

/** 售后的种类。取值与 {@code ck_after_sale_type} 一一对应。两种都是整单退款，区别只在要不要先把货寄回。 */
public enum AfterSaleType {

    /** 仅退款：还没发货，或发了货但不需要寄回（比如快递丢件，由店主决定）。 */
    REFUND_ONLY,

    /** 退货退款：买家先把货寄回，店主确认收到后退款。 */
    RETURN_AND_REFUND
}
