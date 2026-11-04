package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.AfterSaleType;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 售后单的只读投影：买家、店主、平台看到的是同一份。
 *
 * @param buyerUserId   下单的买家（与订单视图一致）
 * @param paymentMethod 订单是怎么付的：退款原路退回
 * @param refundAmount  整单要退回的钱（余额或现金付的单）；积分付的单为 null
 * @param refundPoints  整单要退回的积分（积分付的单）；其余为 0
 * @param dueAt         当前这一步的期限（店主答复、买家申请介入、买家寄回、店主确认收货）；不等人处理时为 null
 * @param resolutionNote 店主拒绝的原因、平台驳回的理由，或系统关闭的说明
 * @param returnReceiverName    退货寄给谁（同意退货时店铺退货地址的快照）；仅退款、或还没同意时为 null
 * @param returnReceiverAddress 退货寄到哪：一行完整地址
 */
public record AfterSaleView(
        long id,
        long orderId,
        String orderNo,
        long buyerUserId,
        long merchantId,
        String merchantName,
        AfterSaleType type,
        AfterSaleStatus status,
        String reason,
        String resolutionNote,
        Instant dueAt,
        String returnReceiverName,
        String returnReceiverPhone,
        String returnReceiverAddress,
        String returnCarrier,
        String returnTrackingNo,
        Instant returnShippedAt,
        PaymentMethod paymentMethod,
        BigDecimal refundAmount,
        long refundPoints,
        Instant createdAt,
        Instant closedAt
) {
}
