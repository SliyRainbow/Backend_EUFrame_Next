package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OrderAutoConfirmReceiptJobTest {

    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");

    private final OrderShippingService shipping = mock(OrderShippingService.class);

    private static ShopOrder seedShipped(InMemoryOrders orders, String orderNo, Instant shippedAt) {
        ShopOrder order = OrderTestFixtures.pendingOrder(orderNo, 21L, 11L,
                List.of(OrderLine.of(100L, 1L, "亚克力立牌", "标准款", new BigDecimal("39.90"), null, 1)),
                "key-" + orderNo, shippedAt.minus(Duration.ofHours(1)));
        order.markPaid(PaymentMethod.CASH, shippedAt.minus(Duration.ofMinutes(30)));
        order.ship("顺丰速运", "SF-" + orderNo, null, shippedAt);
        return orders.save(order);
    }

    private OrderAutoConfirmReceiptJob job(OrderPersistencePort orders, Clock clock) {
        return new OrderAutoConfirmReceiptJob(orders, shipping, mock(ScheduledTaskRunner.class), clock);
    }

    @Test
    void onlyShippedOrdersPastTheConfirmWindowAreAutoConfirmed() {
        InMemoryOrders orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));
        Duration window = OrderAutoConfirmReceiptJob.CONFIRM_WINDOW;
        ShopOrder fresh = seedShipped(orders, "FRESH", NOW.minus(window).plusSeconds(60));
        ShopOrder overdue = seedShipped(orders, "OVERDUE", NOW.minus(window).minusSeconds(60));
        ShopOrder pending = orders.save(OrderTestFixtures.pendingOrder("PENDING", 21L, 11L,
                List.of(OrderLine.of(100L, 1L, "亚克力立牌", "标准款", new BigDecimal("39.90"), null, 1)),
                "key-PENDING", NOW.minus(Duration.ofDays(30))));

        job(orders, Clock.fixed(NOW, ZoneOffset.UTC)).sweepBatch();

        verify(shipping).confirmReceiptBySystem(overdue.id());
        verify(shipping, never()).confirmReceiptBySystem(fresh.id());
        verify(shipping, never()).confirmReceiptBySystem(pending.id());
    }

    @Test
    void oneFailingOrderDoesNotBlockTheOthers() {
        InMemoryOrders orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));
        Duration window = OrderAutoConfirmReceiptJob.CONFIRM_WINDOW;
        ShopOrder first = seedShipped(orders, "1", NOW.minus(window).minus(Duration.ofHours(2)));
        ShopOrder second = seedShipped(orders, "2", NOW.minus(window).minus(Duration.ofHours(1)));
        doThrow(new BusinessException(409, "commerce.order.confirm_conflict", "冲突"))
                .when(shipping).confirmReceiptBySystem(first.id());

        job(orders, Clock.fixed(NOW, ZoneOffset.UTC)).sweepBatch();

        verify(shipping).confirmReceiptBySystem(second.id());
    }

    @Test
    void sweepBatchQueriesLightweightIdsWithoutHydratingOrders() {
        OrderPersistencePort port = mock(OrderPersistencePort.class);
        Instant cutoff = NOW.minus(OrderAutoConfirmReceiptJob.CONFIRM_WINDOW);
        when(port.findShippedIdsBefore(cutoff, OrderAutoConfirmReceiptJob.BATCH_SIZE))
                .thenReturn(List.of(201L, 202L));

        job(port, Clock.fixed(NOW, ZoneOffset.UTC)).sweepBatch();

        verify(port).findShippedIdsBefore(cutoff, OrderAutoConfirmReceiptJob.BATCH_SIZE);
        verify(port, never()).findShippedBefore(any());
        verify(port, never()).findShippedBefore(any(), anyInt());
        verify(shipping).confirmReceiptBySystem(201L);
        verify(shipping).confirmReceiptBySystem(202L);
    }

    @Test
    void emptyBatchDoesNotInvokeShipping() {
        InMemoryOrders orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));

        job(orders, Clock.fixed(NOW, ZoneOffset.UTC)).sweepBatch();

        verifyNoInteractions(shipping);
    }
}
