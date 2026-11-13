package com.eypasoft.euframe.commerce.order.application.port.out;

import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 订单对现金支付通道的两个问题，由 payment 子域实现。
 *
 * <p>payment 依赖 order（结算要改订单），所以端口放在这边、实现放在那边——
 * 反过来让 order 直接调 payment，两个子域就成了环。</p>
 */
public interface CashPaymentPort {

    /**
     * 在关单前核实进行中的现金支付；已收款时按统一结算规则处理。
     *
     * <p>调用必须位于数据库事务外，通道核对后的落账由实现以独立事务完成。</p>
     *
     * @return 无进行中的支付或通道确认未付款时为 true；已收款并完成结算时为 false
     * @throws BusinessException 通道不可用时返回 502，调用方须保留订单并等待重试
     */
    boolean confirmUnpaid(long orderId);

    /**
     * 关闭订单的进行中现金支付尝试，须与订单离开待付款状态同事务提交。
     * 关闭后到达的收款登记为待退款，不再次结清订单。
     */
    void closeOpenPayments(long orderId);
}
