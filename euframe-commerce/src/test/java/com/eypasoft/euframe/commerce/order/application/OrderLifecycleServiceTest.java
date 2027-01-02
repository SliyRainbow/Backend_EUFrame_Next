package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.order.application.RecordingCashPayments.Channel;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.product.application.port.out.StockPort;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 取消与超时回收。重点是审计问题 4：关单之前先问现金通道，钱可能已经在路上。
 */
class OrderLifecycleServiceTest {

    private static final long BUYER = 21L;
    private static final long SKU = 7L;
    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");

    private InMemoryOrders orders;
    private InMemoryStock stock;
    private RecordingCashPayments cashPayments;
    private RecordingOrderNotifications notifications;
    private OrderLifecycleService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        orders = new InMemoryOrders(clock);
        stock = new InMemoryStock();
        stock.setStock(SKU, 10);
        cashPayments = new RecordingCashPayments();
        notifications = new RecordingOrderNotifications();
        MerchantStorageStub merchants = new MerchantStorageStub(11L, 31L);
        service = new OrderLifecycleService(orders, stock, cashPayments, merchants.directory(),
                notifications.notifier(merchants), TransactionOperations.withoutTransaction(), clock);
    }

    /** 一张买了 2 件的待付订单；库存已按结算扣过（10 → 8）。 */
    private ShopOrder pending() {
        stock.deduct(SKU, 2, NOW);
        return orders.save(OrderTestFixtures.pendingOrder("202609200001", BUYER, 11L,
                List.of(OrderLine.of(100L, SKU, "亚克力立牌", "标准款", new BigDecimal("39.90"), null, 2)),
                "key-1", NOW));
    }

    private void settleByChannel(ShopOrder order) {
        order.markPaid(PaymentMethod.CASH, NOW);
        orders.save(order);
    }

    // ------------------------------------------------------------------
    // 买家取消
    // ------------------------------------------------------------------

    @Test
    void cancellingRestoresStockClosesTheCashPaymentAndLeavesATrail() {
        ShopOrder order = pending();

        OrderView cancelled = service.cancelByBuyer(BUYER, order.id());

        assertThat(cancelled.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(cancelled.cancelReason()).isEqualTo("买家主动取消");
        assertThat(stock.stockOf(SKU)).isEqualTo(10);
        // 先问过通道，再在锁住订单的事务里关单、关掉旧的支付链接
        assertThat(cashPayments.confirmed()).containsExactly(order.id());
        assertThat(orders.lockedOrderIds()).contains(order.id());
        assertThat(cashPayments.closed()).containsExactly(order.id());
        assertThat(orders.findEvents(order.id())).singleElement().satisfies(event -> {
            assertThat(event.to()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(event.actor()).isEqualTo(OrderActor.BUYER);
        });
        // 买家自己取消的，不再通知买家自己
        assertThat(notifications.published()).isEmpty();
    }

    @Test
    void anOrderTheChannelHasAlreadyBeenPaidForIsNotCancelled() {
        ShopOrder order = pending();
        // 买家刚付完款、通知还没到：核对时通道说已付，按支付结清
        cashPayments.channelSays(Channel.PAID, () -> settleByChannel(order));

        assertThatThrownBy(() -> service.cancelByBuyer(BUYER, order.id()))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(409))
                .hasMessageContaining("已经付款");
        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
        // 库存没有被放出去
        assertThat(stock.stockOf(SKU)).isEqualTo(8);
    }

    @Test
    void whenTheChannelCannotBeReachedTheOrderStaysOpen() {
        ShopOrder order = pending();
        cashPayments.channelSays(Channel.UNREACHABLE);

        // 查不到不能当成没付：宁可晚点关单
        assertThatThrownBy(() -> service.cancelByBuyer(BUYER, order.id()))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(502));
        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(stock.stockOf(SKU)).isEqualTo(8);
        assertThat(cashPayments.closed()).isEmpty();
    }

    @Test
    void aPaidOrderIsRejectedWithoutAskingTheChannel() {
        ShopOrder order = pending();
        settleByChannel(order);

        assertThatThrownBy(() -> service.cancelByBuyer(BUYER, order.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能取消");
        assertThat(cashPayments.confirmed()).isEmpty();
    }

    @Test
    void someoneElsesOrderLooksLikeItDoesNotExist() {
        ShopOrder order = pending();

        assertThatThrownBy(() -> service.cancelByBuyer(99L, order.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("订单不存在");
        assertThat(cashPayments.confirmed()).isEmpty();
    }

    // ------------------------------------------------------------------
    // 超时回收
    // ------------------------------------------------------------------

    @Test
    void anOverdueOrderIsCancelledBySystemAfterTheChannelConfirmsItIsUnpaid() {
        ShopOrder order = pending();

        service.cancelOverdue(order.id(), false);

        ShopOrder cancelled = orders.findById(order.id()).orElseThrow();
        assertThat(cancelled.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(cancelled.cancelReason()).contains("超时未支付");
        assertThat(orders.findEvents(order.id()).getFirst().actor()).isEqualTo(OrderActor.SYSTEM);
        assertThat(stock.stockOf(SKU)).isEqualTo(10);
        assertThat(notifications.eventsFor(BUYER))
                .containsExactly(OrderNotificationPort.Event.ORDER_TIMEOUT_CANCELLED);
    }

    @Test
    void anOverdueOrderPaidOnTheChannelIsSettledNotCancelled() {
        ShopOrder order = pending();
        cashPayments.channelSays(Channel.PAID, () -> settleByChannel(order));

        service.cancelOverdue(order.id(), false);

        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
        assertThat(stock.stockOf(SKU)).isEqualTo(8);
    }

    @Test
    void anUnreachableChannelPostponesTheTimeoutUntilTheGraceRunsOut() {
        ShopOrder order = pending();
        cashPayments.channelSays(Channel.UNREACHABLE);

        // 还在宽限期里：留给下一轮
        assertThatThrownBy(() -> service.cancelOverdue(order.id(), false)).isInstanceOf(BusinessException.class);
        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.PENDING_PAYMENT);

        // 宽限期过了：库存不能被一个故障的通道无限期占着，照样关（之后到账的钱记成待退款）
        service.cancelOverdue(order.id(), true);
        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(cashPayments.closed()).containsExactly(order.id());
    }

    @Test
    void anOrderPaidMeanwhileIsLeftAlone() {
        ShopOrder order = pending();
        settleByChannel(order);

        service.cancelOverdue(order.id(), false);

        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
        assertThat(cashPayments.closed()).isEmpty();
    }

    @Test
    void cancellingMultiSkuOrderRestoresAllSkusInSingleAscendingBatchAndSkipsDeletedSkus() {
        long skuA = 7L;
        long skuB = 12L;
        long skuC = 25L;
        stock.setStock(skuA, 6);
        stock.setStock(skuB, null);
        stock.setStock(skuC, 4);

        StockPort recordingStock = mock(StockPort.class);
        doAnswer(invocation -> {
            List<StockPort.StockDeduction> batch = invocation.getArgument(0);
            Instant at = invocation.getArgument(1);
            stock.restoreAll(batch, at);
            return null;
        }).when(recordingStock).restoreAll(any(), any());
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        MerchantStorageStub merchants = new MerchantStorageStub(11L, 31L);
        OrderLifecycleService batchedService = new OrderLifecycleService(orders, recordingStock, cashPayments,
                merchants.directory(), notifications.notifier(merchants),
                TransactionOperations.withoutTransaction(), clock);

        ShopOrder order = orders.save(OrderTestFixtures.pendingOrder("202609200002", BUYER, 11L,
                List.of(
                        OrderLine.of(103L, skuC, "挂件", "标准款", new BigDecimal("19.90"), null, 2),
                        OrderLine.of(104L, null, "已删规格", "旧款", new BigDecimal("9.90"), null, 5),
                        OrderLine.of(102L, skuB, "不限量徽章", "标准款", new BigDecimal("12.00"), null, 3),
                        OrderLine.of(101L, skuA, "亚克力立牌", "标准款", new BigDecimal("39.90"), null, 1),
                        OrderLine.of(101L, skuA, "亚克力立牌", "标准款", new BigDecimal("39.90"), null, 2)),
                "key-multi", NOW));

        batchedService.cancelByBuyer(BUYER, order.id());

        List<StockPort.StockDeduction> expectedBatch = List.of(
                new StockPort.StockDeduction(skuA, 1),
                new StockPort.StockDeduction(skuA, 2),
                new StockPort.StockDeduction(skuB, 3),
                new StockPort.StockDeduction(skuC, 2));
        verify(recordingStock, times(1)).restoreAll(expectedBatch, NOW);
        verify(recordingStock, never()).restore(anyLong(), anyInt(), any());
        assertThat(stock.restoreBatches()).containsExactly(expectedBatch);
        assertThat(stock.stockOf(skuA)).isEqualTo(9);
        assertThat(stock.stockOf(skuB)).isNull();
        assertThat(stock.stockOf(skuC)).isEqualTo(6);
    }

    @Test
    void cancellingOrderWithOnlyDeletedSkusDoesNotInvokeStockRestoration() {
        ShopOrder order = orders.save(OrderTestFixtures.pendingOrder("202609200003", BUYER, 11L,
                List.of(OrderLine.of(104L, null, "已删规格", "旧款", new BigDecimal("9.90"), null, 2)),
                "key-deleted-sku", NOW));

        service.cancelByBuyer(BUYER, order.id());

        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stock.restoreBatches()).isEmpty();
    }
}
