package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.domain.RefundStatus;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 一笔退款的只读投影。
 *
 * @param afterSaleId    售后单；退回没能入账的现金时为 null
 * @param payNo          退的是哪一笔现金收款（我们发给通道的单号）；积分、余额退款为 null
 * @param channelTradeNo 那笔收款的通道流水号：到通道后台核对就查它；积分、余额退款为 null
 * @param amount         退回的钱；积分退款为 null
 * @param points         退回的积分；余额与现金退款为 null
 * @param failureReason  没退成或结果不明的原因（通道的说明）；其余为 null
 */
public record RefundView(
        long id,
        String refundNo,
        long orderId,
        String orderNo,
        Long afterSaleId,
        String payNo,
        String channelTradeNo,
        PaymentMethod method,
        BigDecimal amount,
        Long points,
        RefundStatus status,
        String failureReason,
        Instant createdAt,
        Instant finishedAt
) {
}
