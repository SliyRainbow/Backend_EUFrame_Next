package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderQueryServiceTest {

    private static final long BUYER_ID = 101L;
    private static final long MERCHANT_ID = 202L;
    private static final Instant NOW = Instant.parse("2026-10-01T12:00:00Z");

    @Test
    void listMineTrimsKeywordAndNormalizesBlankToNull() {
        OrderPersistencePort orders = mock(OrderPersistencePort.class);
        MerchantDirectory merchants = mock(MerchantDirectory.class);
        ShopOrder order = ShopOrder.rehydrate(1L, "ORD-2026-01", BUYER_ID, MERCHANT_ID, null,
                List.of(new OrderLine(11L, 1L, 2L, "Acrylic Stand", "Standard", null, new BigDecimal("39.00"), null, 1)),
                OrderStatus.PAID, null, NOW, null, null, NOW, null, null,
                OrderTestFixtures.pendingOrder("ORD-2026-01", BUYER_ID, MERCHANT_ID,
                        List.of(OrderLine.of(1L, 2L, "Acrylic Stand", "Standard", new BigDecimal("39.00"), null, 1)),
                        null, NOW).charges(),
                true);
        PageWindow window = new PageWindow(0, 20);
        when(orders.findByBuyer(eq(BUYER_ID), any(), any(), eq(window)))
                .thenReturn(PageResult.of(List.of(order), window, 1));
        when(merchants.summariesOf(List.of(MERCHANT_ID)))
                .thenReturn(Map.of(MERCHANT_ID, new MerchantSummary(MERCHANT_ID, "Ponyville Shop", null, true)));

        OrderQueryService service = new OrderQueryService(orders, merchants);

        var trimmed = service.listMine(BUYER_ID, OrderStatus.PAID, "  Acrylic  ", window);
        assertThat(trimmed.content()).singleElement().satisfies(view -> {
            assertThat(view.orderNo()).isEqualTo("ORD-2026-01");
            assertThat(view.merchantName()).isEqualTo("Ponyville Shop");
        });
        verify(orders).findByBuyer(BUYER_ID, OrderStatus.PAID, "Acrylic", window);

        service.listMine(BUYER_ID, null, "   ", window);
        verify(orders).findByBuyer(eq(BUYER_ID), isNull(), isNull(), eq(window));

        service.listMine(BUYER_ID, OrderStatus.PENDING_PAYMENT, "", window);
        verify(orders).findByBuyer(eq(BUYER_ID), eq(OrderStatus.PENDING_PAYMENT), isNull(), eq(window));
    }

    @Test
    void listAndGetMineRespectAllowPointsPaymentPolicyAndReturnBuyerNote() {
        OrderPersistencePort orders = mock(OrderPersistencePort.class);
        MerchantDirectory merchants = mock(MerchantDirectory.class);
        com.eypasoft.euframe.common.service.RuntimeSettingsProvider runtimeSettings =
                mock(com.eypasoft.euframe.common.service.RuntimeSettingsProvider.class);
        when(runtimeSettings.allowPointsPayment()).thenReturn(false);

        ShopOrder dualOrder = ShopOrder.rehydrate(1L, "ORD-2026-02", BUYER_ID, MERCHANT_ID, null,
                List.of(new OrderLine(11L, 1L, 2L, "Dual Stand", "Standard", null, new BigDecimal("39.00"), 500L, 1)),
                OrderStatus.PENDING_PAYMENT, null, null, null, null, NOW, null, null,
                OrderTestFixtures.pendingOrder("ORD-2026-02", BUYER_ID, MERCHANT_ID,
                        List.of(OrderLine.of(1L, 2L, "Dual Stand", "Standard", new BigDecimal("39.00"), 500L, 1)),
                        null, NOW).charges(),
                true, "请尽快发货");
        PageWindow window = new PageWindow(0, 20);
        when(orders.findByBuyer(BUYER_ID, null, null, window)).thenReturn(PageResult.of(List.of(dualOrder), window, 1));
        when(orders.findById(1L)).thenReturn(java.util.Optional.of(dualOrder));
        when(orders.findEvents(1L)).thenReturn(List.of());
        when(merchants.summariesOf(List.of(MERCHANT_ID))).thenReturn(Map.of());
        when(merchants.summaryOf(MERCHANT_ID)).thenReturn(java.util.Optional.empty());

        OrderQueryService service = new OrderQueryService(orders, merchants, runtimeSettings);

        assertThat(service.listMine(BUYER_ID, null, null, window).content()).singleElement().satisfies(view -> {
            assertThat(view.cashPayable()).isTrue();
            assertThat(view.pointsPayable()).isFalse();
            assertThat(view.buyerNote()).isEqualTo("请尽快发货");
        });
        assertThat(service.getMine(BUYER_ID, 1L).order()).satisfies(view -> {
            assertThat(view.cashPayable()).isTrue();
            assertThat(view.pointsPayable()).isFalse();
            assertThat(view.buyerNote()).isEqualTo("请尽快发货");
        });
    }
}
