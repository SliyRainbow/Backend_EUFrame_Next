package com.eypasoft.euframe.commerce.order.domain;

/** 订单事件的处置主体。谁触发的迁移，事后对账与追责靠它分清。 */
public enum OrderActor {
    BUYER,
    MERCHANT,
    ADMIN,
    /** 系统动作：超时取消这类没有操作人的迁移。 */
    SYSTEM
}
