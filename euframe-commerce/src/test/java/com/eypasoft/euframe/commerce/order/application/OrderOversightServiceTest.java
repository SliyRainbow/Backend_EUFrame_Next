package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrderOversightServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-03T08:00:00Z");
    private static final PageWindow FIRST_PAGE = new PageWindow(0, 20);

    private InMemoryOrders orders;
    private OrderOversightService service;

    @BeforeEach
    void setUp() {
        orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));
        MerchantStorageStub merchants = new MerchantStorageStub(11L, 31L).withShop(12L, 32L);
        IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
        when(accounts.findByIds(anyCollection())).thenAnswer(invocation -> {
            Collection<Long> ids = invocation.getArgument(0);
            return ids.contains(21L)
                    ? Map.of(21L, new IdentityAccountView(21L, "pipbuck", "小皮",
                            "/api/content/media-assets/9001/content", null, "USER", 1, 1L, 3))
                    : Map.of();
        });
        service = new OrderOversightService(orders, merchants.directory(), accounts);
    }

    private ShopOrder order(String orderNo, long merchantId) {
        return orders.save(OrderTestFixtures.pendingOrder(orderNo, 21L, merchantId,
                List.of(OrderLine.of(100L, 1L, "亚克力立牌", "标准款", new BigDecimal("39.90"), null, 1)),
                "key-" + orderNo, NOW));
    }

    @Test
    void theWholeSiteNewestFirstFilterableByStatusAndShop() {
        ShopOrder pending = order("202610030001", 11L);
        ShopOrder paid = order("202610030002", 12L);
        paid.markPaid(PaymentMethod.CASH, NOW);
        orders.save(paid);

        assertThat(service.list(null, null, FIRST_PAGE).content()).extracting(OrderView::id)
                .containsExactly(paid.id(), pending.id());
        assertThat(service.list(OrderStatus.PAID, null, FIRST_PAGE).content()).extracting(OrderView::id)
                .containsExactly(paid.id());
        assertThat(service.list(null, 11L, FIRST_PAGE).content()).singleElement().satisfies(view -> {
            assertThat(view.id()).isEqualTo(pending.id());
            // 店铺名片与买家名片均按页一次批量取，随订单下发
            assertThat(view.merchantName()).isEqualTo(MerchantStorageStub.DISPLAY_NAME);
            assertThat(view.buyerName()).isEqualTo("小皮");
            assertThat(view.buyerAvatarUrl()).isEqualTo("/api/content/media-assets/9001/content");
        });
    }

    @Test
    void anOrderNumberFindsExactlyThatOrder() {
        ShopOrder order = order("202610030003", 11L);

        assertThat(service.findByOrderNo(" 202610030003 ")).hasValueSatisfying(view -> {
            assertThat(view.id()).isEqualTo(order.id());
            assertThat(view.buyerName()).isEqualTo("小皮");
            assertThat(view.buyerAvatarUrl()).isEqualTo("/api/content/media-assets/9001/content");
        });
        assertThat(service.findByOrderNo("202610039999")).isEmpty();
        assertThat(service.findByOrderNo("  ")).isEmpty();
    }

    @Test
    void theTimelineShowsEveryStepInOrder() {
        ShopOrder order = order("202610030004", 11L);
        orders.appendEvent(order.id(), null, OrderStatus.PENDING_PAYMENT, OrderActor.BUYER, 21L, null);
        orders.appendEvent(order.id(), OrderStatus.PENDING_PAYMENT, OrderStatus.CANCELLED, OrderActor.SYSTEM, null,
                "超时未支付，系统自动取消");

        assertThat(service.timeline(order.id())).satisfiesExactly(
                created -> {
                    assertThat(created.from()).isNull();
                    assertThat(created.actor()).isEqualTo("BUYER");
                },
                cancelled -> {
                    assertThat(cancelled.to()).isEqualTo(OrderStatus.CANCELLED);
                    assertThat(cancelled.actor()).isEqualTo("SYSTEM");
                    assertThat(cancelled.note()).contains("超时未支付");
                });
    }

    @Test
    void anUnknownOrderIsA404() {
        assertThatThrownBy(() -> service.get(999L))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(404));
        assertThatThrownBy(() -> service.timeline(999L))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(404));
    }
}
