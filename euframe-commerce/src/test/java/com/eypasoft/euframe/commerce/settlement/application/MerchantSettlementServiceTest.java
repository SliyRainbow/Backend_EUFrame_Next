package com.eypasoft.euframe.commerce.settlement.application;

import com.eypasoft.euframe.commerce.aftersale.application.InMemoryAfterSales;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.domain.AfterSaleType;
import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.settlement.application.MerchantSettlementService.SettlementSummary;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantSettlement;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.user.api.WalletPayment;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.mockito.AdditionalAnswers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MerchantSettlementServiceTest {

    private static final long MERCHANT = 11L;
    private static final long SHOPKEEPER = 31L;
    private static final long BUYER = 21L;
    private static final Instant RECEIVED = Instant.parse("2026-10-01T08:00:00Z");
    /** 售后期限加安全余量刚过去的那一刻。 */
    private static final Instant DUE = RECEIVED.plus(AfterSale.AFTER_RECEIPT_WINDOW)
            .plus(MerchantSettlementService.SAFETY_MARGIN).plusSeconds(1);

    private final InMemoryOrders orders = new InMemoryOrders(Clock.fixed(RECEIVED, ZoneOffset.UTC));
    private final InMemoryAfterSales afterSales = new InMemoryAfterSales(orders);
    private final MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, SHOPKEEPER);
    private final WalletPayment wallet = mock(WalletPayment.class);
    private final InMemorySettlements settlements = new InMemorySettlements(orders, afterSales);
    private final InMemoryPayouts payouts = new InMemoryPayouts();
    private final AtomicInteger orderSequence = new AtomicInteger();

    private MerchantSettlementService serviceAt(Instant now) {
        return new MerchantSettlementService(settlements, payouts, orders, afterSales, merchants, merchants.workspace(),
                wallet, TransactionOperations.withoutTransaction(), Clock.fixed(now, ZoneOffset.UTC));
    }

    /** 两件同款（单价 39.90 元或 400 积分），已付款、已发货，在 {@code receivedAt} 确认收货。 */
    private ShopOrder fulfilledOrder(PaymentMethod method, Instant receivedAt) {
        return fulfilledOrder(MERCHANT, method, receivedAt);
    }

    private ShopOrder fulfilledOrder(long merchantId, PaymentMethod method, Instant receivedAt) {
        ShopOrder order = paidOrder(merchantId, method);
        order.ship("顺丰速运", "SF1001", null, receivedAt.minus(Duration.ofDays(2)));
        order.confirmReceipt(receivedAt);
        return orders.save(order);
    }

    private ShopOrder paidOrder(PaymentMethod method) {
        return paidOrder(MERCHANT, method);
    }

    private ShopOrder paidOrder(long merchantId, PaymentMethod method) {
        String orderNo = "20261001" + String.format("%04d", orderSequence.incrementAndGet());
        ShopOrder order = OrderTestFixtures.pendingOrder(orderNo, BUYER, merchantId,
                List.of(OrderLine.of(100L, 7L, "亚克力立牌", "标准款", new BigDecimal("39.90"), 400L, 2)),
                "key-" + orderNo, RECEIVED.minus(Duration.ofDays(3)));
        order.markPaid(method, RECEIVED.minus(Duration.ofDays(3)));
        return orders.save(order);
    }

    @Test
    void aReceivedOrderIsSettledOnceTheAfterSalesWindowHasPassed() {
        ShopOrder order = fulfilledOrder(PaymentMethod.CASH, RECEIVED);

        assertThat(serviceAt(DUE).settle(order.id())).isTrue();

        assertThat(orders.findById(order.id()).orElseThrow().settledAt()).isEqualTo(DUE);
        MerchantSettlement settlement = settlements.findByMerchant(MERCHANT, new PageWindow(0, 20)).content().getFirst();
        // 标准分级抽 5%：79.80 → 抽成 3.99，店铺所得 75.81
        assertThat(settlement.grossAmount()).isEqualByComparingTo("79.80");
        assertThat(settlement.commissionRate()).isEqualByComparingTo("0.05");
        assertThat(settlement.commissionAmount()).isEqualByComparingTo("3.99");
        assertThat(settlement.netAmount()).isEqualByComparingTo("75.81");
        verify(wallet, never()).settlePoints(anyLong(), anyLong(), anyString(), anyString(), anyString());
        // 结算一次就够
        assertThat(serviceAt(DUE).settle(order.id())).isFalse();
    }

    @Test
    void nothingIsSettledWhileTheBuyerCanStillAsk() {
        ShopOrder order = fulfilledOrder(PaymentMethod.CASH, RECEIVED);
        Instant almost = RECEIVED.plus(AfterSale.AFTER_RECEIPT_WINDOW).plus(Duration.ofMinutes(30));

        // 售后期限刚过还在安全余量里：各实例时钟有偏差，结算不能与最后一刻的申请撞在一起
        assertThat(serviceAt(almost).settle(order.id())).isFalse();
        assertThat(settlements.findSettleableOrderIds(serviceAt(almost).receivedBefore(), 10)).isEmpty();
        assertThat(orders.findById(order.id()).orElseThrow().settledAt()).isNull();
    }

    @Test
    void anOpenAfterSaleHoldsTheSettlementUntilItEnds() {
        ShopOrder order = fulfilledOrder(PaymentMethod.BALANCE, RECEIVED);
        AfterSale opened = afterSales.save(AfterSale.request(order.id(), order.status(), RECEIVED,
                AfterSaleType.RETURN_AND_REFUND, "有破损", RECEIVED.plus(Duration.ofDays(6))));

        assertThat(serviceAt(DUE).settle(order.id())).isFalse();

        opened.withdraw(DUE);
        afterSales.save(opened);
        assertThat(serviceAt(DUE).settle(order.id())).isTrue();
    }

    @Test
    void aPointsOrderCreditsTheShopkeeperInFull() {
        ShopOrder order = fulfilledOrder(PaymentMethod.POINTS, RECEIVED);

        serviceAt(DUE).settle(order.id());

        // 积分付款不抽成；键带前缀，不与店主自己买东西时的扣款键相撞
        verify(wallet).settlePoints(eq(SHOPKEEPER), eq(800L), eq(MerchantSettlementService.POINTS_BUSINESS_TYPE),
                eq("SETTLE:" + order.orderNo()), anyString());
        assertThat(settlements.findByMerchant(MERCHANT, new PageWindow(0, 20)).content().getFirst().points())
                .isEqualTo(800L);
    }

    @Test
    void ordersThatWereNotFulfilledAreNeverSettled() {
        ShopOrder shipped = paidOrder(PaymentMethod.CASH);
        shipped.ship("顺丰速运", "SF1002", null, RECEIVED);
        orders.save(shipped);
        ShopOrder refunded = fulfilledOrder(PaymentMethod.CASH, RECEIVED);
        refunded.markRefunded();
        orders.save(refunded);

        assertThat(serviceAt(DUE).settle(shipped.id())).isFalse();
        assertThat(serviceAt(DUE).settle(refunded.id())).isFalse();
    }

    @Test
    void aSettledOrderCanNoLongerBeRefunded() {
        ShopOrder order = fulfilledOrder(PaymentMethod.CASH, RECEIVED);
        serviceAt(DUE).settle(order.id());

        ShopOrder settled = orders.findById(order.id()).orElseThrow();
        assertThatThrownBy(settled::markRefunded).isInstanceOf(BusinessException.class)
                .hasMessageContaining("已经结算");
    }

    @Test
    void theShopkeeperSeesWhatWasSettledAndWhatIsStillOnItsWay() {
        ShopOrder settledOrder = fulfilledOrder(PaymentMethod.CASH, RECEIVED);
        paidOrder(PaymentMethod.CASH);
        paidOrder(PaymentMethod.POINTS);
        MerchantSettlementService service = serviceAt(DUE);
        service.settle(settledOrder.id());

        SettlementSummary summary = service.summaryOf(SHOPKEEPER);

        assertThat(summary.settledNetAmount()).isEqualByComparingTo("75.81");
        assertThat(summary.settledCommissionAmount()).isEqualByComparingTo("3.99");
        assertThat(summary.settledOrders()).isEqualTo(1L);
        assertThat(summary.pendingAmount()).isEqualByComparingTo("79.80");
        assertThat(summary.pendingPoints()).isEqualTo(800L);
        // 还没提现：结算到手的都能提
        assertThat(summary.withdrawingAmount()).isEqualByComparingTo("0");
        assertThat(summary.withdrawnAmount()).isEqualByComparingTo("0");
        assertThat(summary.availableAmount()).isEqualByComparingTo("75.81");
        assertThat(service.listMine(SHOPKEEPER, new PageWindow(0, 20)).content()).singleElement()
                .satisfies(view -> assertThat(view.orderNo()).isEqualTo(settledOrder.orderNo()));
        // 不是店主的人看不到
        assertThatThrownBy(() -> service.summaryOf(BUYER)).isInstanceOf(BusinessException.class);
    }

    @Test
    void theJobSettlesEverythingThatIsDue() {
        ShopOrder first = fulfilledOrder(PaymentMethod.CASH, RECEIVED);
        ShopOrder second = fulfilledOrder(PaymentMethod.POINTS, RECEIVED.plusSeconds(60));
        ShopOrder notYet = fulfilledOrder(PaymentMethod.CASH, DUE.minus(Duration.ofDays(1)));
        MerchantSettlementService service = serviceAt(DUE.plusSeconds(60));
        ScheduledTaskRunner runNow = (name, lease, task) -> {
            task.run();
            return true;
        };

        new MerchantSettlementJob(settlements, service, runNow).sweep();

        assertThat(orders.findById(first.id()).orElseThrow().settledAt()).isNotNull();
        assertThat(orders.findById(second.id()).orElseThrow().settledAt()).isNotNull();
        assertThat(orders.findById(notYet.id()).orElseThrow().settledAt()).isNull();
    }

    @Test
    void listMineUsesOrderNoProjectionInsteadOfLoadingFullOrders() {
        ShopOrder settledOrder = fulfilledOrder(PaymentMethod.CASH, RECEIVED);
        serviceAt(DUE).settle(settledOrder.id());
        OrderPersistencePort mockedOrders = mock(OrderPersistencePort.class);
        when(mockedOrders.findOrderNosByIds(List.of(settledOrder.id())))
                .thenReturn(Map.of(settledOrder.id(), settledOrder.orderNo()));
        MerchantSettlementService service = new MerchantSettlementService(
                settlements, payouts, mockedOrders, afterSales, merchants, merchants.workspace(),
                wallet, TransactionOperations.withoutTransaction(), Clock.fixed(DUE, ZoneOffset.UTC));

        assertThat(service.listMine(SHOPKEEPER, new PageWindow(0, 20)).content()).singleElement()
                .satisfies(view -> assertThat(view.orderNo()).isEqualTo(settledOrder.orderNo()));

        verify(mockedOrders).findOrderNosByIds(List.of(settledOrder.id()));
        verify(mockedOrders, never()).findAllByIds(any());
    }

    @Test
    void sweepBatchLoadsCommissionTiersOnceAcrossMultipleOrdersAndPreservesCommissions() {
        long premiumMerchant = 12L;
        long premiumShopkeeper = 32L;
        merchants.withShop(premiumMerchant, premiumShopkeeper);
        merchants.save(new Merchant(premiumMerchant, premiumShopkeeper, MerchantStorageStub.DISPLAY_NAME,
                null, null, MerchantStatus.ACTIVE, "PREMIUM"));

        ShopOrder standardCash = fulfilledOrder(MERCHANT, PaymentMethod.CASH, RECEIVED);
        ShopOrder standardBalance = fulfilledOrder(MERCHANT, PaymentMethod.BALANCE, RECEIVED.plusSeconds(30));
        ShopOrder premiumCash = fulfilledOrder(premiumMerchant, PaymentMethod.CASH, RECEIVED.plusSeconds(60));
        ShopOrder pointsOrder = fulfilledOrder(MERCHANT, PaymentMethod.POINTS, RECEIVED.plusSeconds(90));

        MerchantPersistencePort trackedMerchants = mock(MerchantPersistencePort.class,
                AdditionalAnswers.delegatesTo(merchants));
        MerchantSettlementService service = new MerchantSettlementService(
                settlements, payouts, orders, afterSales, trackedMerchants, merchants.workspace(),
                wallet, TransactionOperations.withoutTransaction(), Clock.fixed(DUE.plusSeconds(120), ZoneOffset.UTC));
        ScheduledTaskRunner runNow = (name, lease, task) -> {
            task.run();
            return true;
        };

        new MerchantSettlementJob(settlements, service, runNow).sweep();

        verify(trackedMerchants, times(1)).findTiers();
        assertThat(orders.findById(standardCash.id()).orElseThrow().settledAt()).isNotNull();
        assertThat(orders.findById(standardBalance.id()).orElseThrow().settledAt()).isNotNull();
        assertThat(orders.findById(premiumCash.id()).orElseThrow().settledAt()).isNotNull();
        assertThat(orders.findById(pointsOrder.id()).orElseThrow().settledAt()).isNotNull();

        List<MerchantSettlement> standardSettlements = settlements.findByMerchant(MERCHANT, new PageWindow(0, 20))
                .content();
        assertThat(standardSettlements).hasSize(3);
        assertThat(standardSettlements).filteredOn(s -> s.orderId() == standardCash.id()).singleElement()
                .satisfies(s -> {
                    assertThat(s.commissionRate()).isEqualByComparingTo("0.05");
                    assertThat(s.commissionAmount()).isEqualByComparingTo("3.99");
                    assertThat(s.netAmount()).isEqualByComparingTo("75.81");
                });
        assertThat(standardSettlements).filteredOn(s -> s.orderId() == standardBalance.id()).singleElement()
                .satisfies(s -> {
                    assertThat(s.commissionRate()).isEqualByComparingTo("0.05");
                    assertThat(s.commissionAmount()).isEqualByComparingTo("3.99");
                    assertThat(s.netAmount()).isEqualByComparingTo("75.81");
                });

        // 优选商户抽 3%：79.80 * 0.03 = 2.394 -> 四舍五入 2.39，店铺所得 77.41
        MerchantSettlement premiumSettlement = settlements.findByMerchant(premiumMerchant, new PageWindow(0, 20))
                .content().getFirst();
        assertThat(premiumSettlement.orderId()).isEqualTo(premiumCash.id());
        assertThat(premiumSettlement.commissionRate()).isEqualByComparingTo("0.03");
        assertThat(premiumSettlement.commissionAmount()).isEqualByComparingTo("2.39");
        assertThat(premiumSettlement.netAmount()).isEqualByComparingTo("77.41");
    }

    @Test
    void sweepBatchSkipsLoadingCommissionTiersWhenNoOrdersAreDue() {
        MerchantPersistencePort trackedMerchants = mock(MerchantPersistencePort.class,
                AdditionalAnswers.delegatesTo(merchants));
        MerchantSettlementService service = new MerchantSettlementService(
                settlements, payouts, orders, afterSales, trackedMerchants, merchants.workspace(),
                wallet, TransactionOperations.withoutTransaction(), Clock.fixed(DUE, ZoneOffset.UTC));
        ScheduledTaskRunner runNow = (name, lease, task) -> {
            task.run();
            return true;
        };

        new MerchantSettlementJob(settlements, service, runNow).sweep();

        verify(trackedMerchants, never()).findTiers();
    }
}
