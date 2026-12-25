package com.eypasoft.euframe.commerce.order.application.port.out;

/**
 * 订单对售后的问题，由 aftersale 子域实现。
 *
 * <p>aftersale 依赖 order（退款要改订单），所以端口放在这边、实现放在那边，与 {@link CashPaymentPort} 同理。</p>
 */
public interface AfterSalePort {

    /**
     * 这张单现在能不能发货：买家申请了退款，店主还没答复、平台还没裁定，或者已经在退款——这时发出去，
     * 钱退了货也到了买家手里。店主拒绝之后可以发（买家仍可申请平台介入，平台裁定时看得到货已发出）。
     *
     * <p>必须在锁住订单行的事务里调用：申请售后也先锁订单，二者于是排队，不会一边刚申请、一边已发货。</p>
     */
    boolean blocksShipping(long orderId);

    /**
     * 判断订单是否存在尚未完结（{@code closed_at IS NULL}）的售后单，供超时自动确认收货在锁单后跳过争议中订单。
     */
    default boolean hasOpenAfterSale(long orderId) {
        return blocksShipping(orderId);
    }
}
