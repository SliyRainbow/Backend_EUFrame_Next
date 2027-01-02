package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.RefundPersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.aftersale.domain.Refund;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleDetail;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.application.port.in.RefundView;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.AfterSaleType;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort.OrderHeader;
import com.eypasoft.euframe.commerce.order.domain.OrderCharges;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptPersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AfterSaleViewAssemblerTest {

    private static final long ORDER_ID = 101L;
    private static final long BUYER_ID = 21L;
    private static final long MERCHANT_ID = 11L;
    private static final Instant NOW = Instant.parse("2026-10-01T08:00:00Z");

    private final AfterSalePersistencePort afterSales = mock(AfterSalePersistencePort.class);
    private final RefundPersistencePort refunds = mock(RefundPersistencePort.class);
    private final OrderPersistencePort orders = mock(OrderPersistencePort.class);
    private final PaymentAttemptPersistencePort attempts = mock(PaymentAttemptPersistencePort.class);
    private final MerchantDirectory merchants = mock(MerchantDirectory.class);
    private final AfterSaleViewAssembler assembler = new AfterSaleViewAssembler(
            afterSales, refunds, orders, attempts, merchants);

    @Test
    void viewsUseOrderHeaderProjectionWithoutLoadingAggregates() {
        AfterSale sale = AfterSale.rehydrate(1L, ORDER_ID, AfterSaleType.REFUND_ONLY, AfterSaleStatus.REQUESTED,
                "不想要了", null, NOW.plusSeconds(3600), null, null, null, null, NOW, null);
        OrderHeader header = new OrderHeader(ORDER_ID, "202610010001", BUYER_ID, MERCHANT_ID,
                PaymentMethod.CASH, new BigDecimal("79.80"), 800L);
        when(orders.findHeadersByIds(List.of(ORDER_ID))).thenReturn(Map.of(ORDER_ID, header));
        when(merchants.summariesOf(List.of(MERCHANT_ID))).thenReturn(Map.of(
                MERCHANT_ID, new MerchantSummary(MERCHANT_ID, "星光小铺", null, true)));

        List<AfterSaleView> views = assembler.views(List.of(sale));

        assertThat(views).singleElement().satisfies(view -> {
            assertThat(view.orderId()).isEqualTo(ORDER_ID);
            assertThat(view.orderNo()).isEqualTo("202610010001");
            assertThat(view.merchantName()).isEqualTo("星光小铺");
            assertThat(view.refundAmount()).isEqualByComparingTo("79.80");
            assertThat(view.refundPoints()).isZero();
        });
        verify(orders).findHeadersByIds(List.of(ORDER_ID));
        verify(orders, never()).findAllByIds(any());
        verify(orders, never()).findById(ORDER_ID);
    }

    @Test
    void refundViewsUseOrderNoProjectionWithoutLoadingAggregates() {
        Refund refund = Refund.rehydrate(5L, "RF-001", ORDER_ID, 1L, 77L, PaymentMethod.CASH,
                new BigDecimal("79.80"), null, RefundStatus.SUCCEEDED, null, null, NOW, NOW);
        PaymentAttempt attempt = PaymentAttempt.create("202610010001-a1", ORDER_ID, new BigDecimal("79.80"));
        attempt.settle("TRADE-1", Map.of(), NOW);
        PaymentAttempt persistedAttempt = PaymentAttempt.rehydrate(77L, attempt.payNo(), ORDER_ID, "EPAY",
                attempt.amount(), attempt.status(), attempt.channelTradeNo(), Map.of(), 0, NOW);
        when(orders.findOrderNosByIds(List.of(ORDER_ID))).thenReturn(Map.of(ORDER_ID, "202610010001"));
        when(attempts.findAllByIds(List.of(77L))).thenReturn(List.of(persistedAttempt));

        List<RefundView> views = assembler.refundViews(List.of(refund));

        assertThat(views).singleElement().satisfies(view -> {
            assertThat(view.orderId()).isEqualTo(ORDER_ID);
            assertThat(view.orderNo()).isEqualTo("202610010001");
            assertThat(view.payNo()).isEqualTo("202610010001-a1");
            assertThat(view.channelTradeNo()).isEqualTo("TRADE-1");
        });
        verify(orders).findOrderNosByIds(List.of(ORDER_ID));
        verify(orders, never()).findAllByIds(any());
        verify(orders, never()).findHeadersByIds(any());
    }

    @Test
    void detailReusesInMemoryOrderWithZeroOrderPortCalls() {
        ShopOrder order = ShopOrder.rehydrate(ORDER_ID, "202610010001", BUYER_ID, MERCHANT_ID, "key-1",
                List.of(OrderLine.of(100L, 7L, "亚克力立牌", "标准款", new BigDecimal("39.90"), 400L, 2)),
                OrderStatus.PAID, PaymentMethod.BALANCE, NOW, null, null, NOW, null, null,
                new OrderCharges(BigDecimal.ZERO, 0L, BigDecimal.ZERO), true);
        AfterSale sale = AfterSale.rehydrate(1L, ORDER_ID, AfterSaleType.REFUND_ONLY, AfterSaleStatus.REFUNDED,
                "不想要了", "同意退款", null, null, null, null, null, NOW, NOW);
        Refund refund = Refund.rehydrate(5L, "RF-001", ORDER_ID, 1L, null, PaymentMethod.BALANCE,
                new BigDecimal("79.80"), null, RefundStatus.SUCCEEDED, null, null, NOW, NOW);
        when(afterSales.findEvents(1L)).thenReturn(List.of());
        when(refunds.findByAfterSale(1L)).thenReturn(List.of(refund));
        when(merchants.summaryOf(MERCHANT_ID))
                .thenReturn(Optional.of(new MerchantSummary(MERCHANT_ID, "星光小铺", null, true)));
        when(attempts.findAllByIds(List.of())).thenReturn(List.of());

        AfterSaleDetail detail = assembler.detail(sale, order);

        assertThat(detail.afterSale().orderNo()).isEqualTo("202610010001");
        assertThat(detail.refunds()).singleElement().satisfies(view -> {
            assertThat(view.orderId()).isEqualTo(ORDER_ID);
            assertThat(view.orderNo()).isEqualTo("202610010001");
        });
        verifyNoInteractions(orders);
    }
}
