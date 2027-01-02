package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort.PendingOrderCandidate;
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
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OrderTimeoutCancellationJobTest {

    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");

    private final OrderLifecycleService lifecycle = mock(OrderLifecycleService.class);

    /** 按给定的创建时间落一张待付订单。 */
    private static ShopOrder seed(InMemoryOrders orders, String orderNo, Instant createdAt) {
        return orders.save(OrderTestFixtures.pendingOrder(orderNo, 21L, 11L,
                List.of(OrderLine.of(100L, 1L, "亚克力立牌", "标准款", new BigDecimal("39.90"), null, 1)),
                "key-" + orderNo, createdAt));
    }

    private OrderTimeoutCancellationJob job(InMemoryOrders orders, Clock clock) {
        return new OrderTimeoutCancellationJob(orders, lifecycle, mock(ScheduledTaskRunner.class), clock);
    }

    @Test
    void onlyOrdersPastTheGraceAreCancelledWhenTheChannelCannotBeReached() {
        InMemoryOrders orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));
        Duration ttl = OrderTimeoutCancellationJob.PENDING_TTL;
        Duration grace = OrderTimeoutCancellationJob.CHANNEL_UNREACHABLE_GRACE;
        ShopOrder fresh = seed(orders, "F", NOW.minus(ttl).plusSeconds(60));
        ShopOrder overdue = seed(orders, "O", NOW.minus(ttl).minusSeconds(60));
        ShopOrder abandoned = seed(orders, "A", NOW.minus(ttl).minus(grace).minusSeconds(60));

        job(orders, Clock.fixed(NOW, ZoneOffset.UTC)).sweepBatch();

        // 还没到存活窗口的不碰；过了窗口的先问通道，查不到就等下一轮；连宽限期也过了的才照样关
        verify(lifecycle, never()).cancelOverdue(eq(fresh.id()), anyBoolean());
        verify(lifecycle).cancelOverdue(overdue.id(), false);
        verify(lifecycle).cancelOverdue(abandoned.id(), true);
    }

    @Test
    void oneFailingOrderDoesNotBlockTheOthers() {
        InMemoryOrders orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));
        ShopOrder first = seed(orders, "1", NOW.minus(Duration.ofHours(2)));
        ShopOrder second = seed(orders, "2", NOW.minus(Duration.ofHours(1)));
        doThrow(new BusinessException(502, "commerce.payment.query_failed", "查不到"))
                .when(lifecycle).cancelOverdue(eq(first.id()), anyBoolean());

        job(orders, Clock.fixed(NOW, ZoneOffset.UTC)).sweepBatch();

        verify(lifecycle).cancelOverdue(eq(second.id()), anyBoolean());
    }

    @Test
    void aSweepStopsAtItsTimeBudgetInsteadOfRunningPastTheLease() {
        InMemoryOrders orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));
        seed(orders, "1", NOW.minus(Duration.ofHours(3)));
        seed(orders, "2", NOW.minus(Duration.ofHours(2)));
        seed(orders, "3", NOW.minus(Duration.ofHours(1)));
        // 每次读时钟都过去 2 分钟：处理完第一张就已超出 3 分钟的预算
        Clock slow = new Clock() {
            private Instant current = NOW;

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                Instant now = current;
                current = current.plus(Duration.ofMinutes(2));
                return now;
            }
        };

        job(orders, slow).sweepBatch();

        verify(lifecycle, org.mockito.Mockito.times(1)).cancelOverdue(anyLong(), anyBoolean());
    }

    @Test
    void sweepBatchQueriesLightweightCandidatesWithoutHydratingOrders() {
        OrderPersistencePort port = mock(OrderPersistencePort.class);
        Instant overdueCutoff = NOW.minus(OrderTimeoutCancellationJob.PENDING_TTL);
        when(port.findPendingCandidatesBefore(overdueCutoff, OrderTimeoutCancellationJob.BATCH_SIZE))
                .thenReturn(List.of(
                        new PendingOrderCandidate(101L, overdueCutoff.minusSeconds(60)),
                        new PendingOrderCandidate(102L, overdueCutoff.minus(OrderTimeoutCancellationJob.CHANNEL_UNREACHABLE_GRACE).minusSeconds(1))));

        new OrderTimeoutCancellationJob(port, lifecycle, mock(ScheduledTaskRunner.class), Clock.fixed(NOW, ZoneOffset.UTC))
                .sweepBatch();

        verify(port).findPendingCandidatesBefore(overdueCutoff, OrderTimeoutCancellationJob.BATCH_SIZE);
        verify(port, never()).findPendingBefore(any(), anyInt());
        verify(lifecycle).cancelOverdue(101L, false);
        verify(lifecycle).cancelOverdue(102L, true);
    }

    @Test
    void emptyBatchDoesNotInvokeLifecycle() {
        InMemoryOrders orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));

        job(orders, Clock.fixed(NOW, ZoneOffset.UTC)).sweepBatch();

        verifyNoInteractions(lifecycle);
    }
}
