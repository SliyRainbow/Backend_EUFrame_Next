package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 管理后台看现金通道的收款：一张单开过哪些支付链接、各自收没收到钱，以及哪些钱收到了却没入账、等着退回。
 *
 * <p>与 {@link OverseeOrdersUseCase} 分开：支付依赖订单，订单不依赖支付；后台需要两边时由后台自己拼。</p>
 */
public interface OverseeCashPaymentsUseCase {

    /** 这张单的现金支付，新的在前。 */
    List<CashPaymentView> paymentsOf(long orderId);

    /** 收到了钱、但那时订单已不能再付的（UNAPPLIED），先到的在前：这些钱必须退回买家。 */
    PageResult<CashPaymentView> refundsDue(PageWindow window);

    /**
     * 一笔现金支付（发给通道的一个支付链接）。
     *
     * @param orderNo        订单号；订单查不到（不该发生）时为 null
     * @param status         CREATED / PAID / CLOSED / UNAPPLIED / RETURNED
     * @param channelTradeNo 通道流水号；没收到钱时为 null。退款凭它
     * @param paidAt         通道收到钱的时刻；没收到钱时为 null
     */
    record CashPaymentView(String payNo, long orderId, String orderNo, String status, BigDecimal amount,
                           String channelTradeNo, Instant paidAt) { }
}
