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
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.user.api.WalletPayment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderPaymentServiceTest {

    private static final long BUYER = 21L;
    private static final long SHOPKEEPER = 31L;
    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");

    private InMemoryOrders orders;
    private WalletPayment wallet;
    private RecordingCashPayments cashPayments;
    private RuntimeSettingsProvider settings;
    private RecordingOrderNotifications notifications;
    private OrderPaymentService service;

    @BeforeEach
    void setUp() {
        orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));
        wallet = mock(WalletPayment.class);
        cashPayments = new RecordingCashPayments();
        settings = mock(RuntimeSettingsProvider.class);
        when(settings.allowPointsPayment()).thenReturn(true);
        notifications = new RecordingOrderNotifications();
        MerchantStorageStub merchants = new MerchantStorageStub(11L, SHOPKEEPER);
        service = new OrderPaymentService(orders, wallet, cashPayments, settings, merchants.directory(),
                notifications.notifier(merchants), TransactionOperations.withoutTransaction(),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private ShopOrder pending(String orderNo, String cash, Long points) {
        return orders.save(OrderTestFixtures.pendingOrder(orderNo, BUYER, 11L,
                List.of(OrderLine.of(100L, 1L, "亚克力立牌", "标准款",
                        cash == null ? null : new BigDecimal(cash), points, 1)), "key-" + orderNo, NOW));
    }

    // ------------------------------------------------------------------
    // 积分支付
    // ------------------------------------------------------------------

    @Test
    void payingWithPointsDebitsThenMarksPaid() {
        ShopOrder order = pending("202609200001", null, 500L);

        OrderView paid = service.payWithPoints(BUYER, order.id());

        verify(wallet).debitPoints(eq(BUYER), eq(500L), eq("ORDER_PAYMENT"), eq(order.orderNo()), anyString());
        // 付款后停在 PAID，等商户发货
        assertThat(paid.status()).isEqualTo(OrderStatus.PAID);
        assertThat(paid.paidAt()).isEqualTo(NOW);
        assertThat(paid.paymentMethod()).isEqualTo(PaymentMethod.POINTS);
        assertThat(orders.findEvents(order.id())).singleElement().satisfies(event -> {
            assertThat(event.to()).isEqualTo(OrderStatus.PAID);
            assertThat(event.actor()).isEqualTo(OrderActor.BUYER);
        });
        // 店主该发货了；买家自己付的款，不再通知买家自己
        assertThat(notifications.eventsFor(SHOPKEEPER)).containsExactly(OrderNotificationPort.Event.MERCHANT_ORDER_PAID);
        assertThat(notifications.eventsFor(BUYER)).isEmpty();
    }

    @Test
    void payingLocksTheOrderAndClosesAnOpenCashPayment() {
        ShopOrder order = pending("202609200002", "39.90", null);

        service.payWithBalance(BUYER, order.id());

        // 先锁订单，与通道结算、取消排队；付清后关掉旧的现金支付链接，
        // 之后若仍在旧支付页付了款，那笔钱记成待退款而不是再结算一次
        assertThat(orders.lockedOrderIds()).contains(order.id());
        assertThat(cashPayments.closed()).containsExactly(order.id());
    }

    // ------------------------------------------------------------------
    // 先问现金通道：钱可能已经在路上
    // ------------------------------------------------------------------

    @Test
    void aCashPaymentThatAlreadyWentThroughIsNotChargedAgain() {
        ShopOrder order = pending("202609200011", "39.90", null);
        // 买家在易支付付完款、通知还没到，又点了余额支付：通道说已付，就按现金结清
        cashPayments.channelSays(RecordingCashPayments.Channel.PAID, () -> {
            order.markPaid(PaymentMethod.CASH, NOW);
            orders.save(order);
        });

        assertThatThrownBy(() -> service.payWithBalance(BUYER, order.id()))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(409))
                .hasMessageContaining("请勿重复付款");
        verify(wallet, never()).debitBalance(anyLong(), org.mockito.ArgumentMatchers.any(), anyString(),
                anyString(), anyString());
        assertThat(orders.findById(order.id()).orElseThrow().paymentMethod()).isEqualTo(PaymentMethod.CASH);
    }

    @Test
    void nothingIsDebitedWhileTheChannelCannotConfirm() {
        ShopOrder order = pending("202609200012", null, 500L);
        cashPayments.channelSays(RecordingCashPayments.Channel.UNREACHABLE);

        assertThatThrownBy(() -> service.payWithPoints(BUYER, order.id()))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(502));
        verify(wallet, never()).debitPoints(anyLong(), anyLong(), anyString(), anyString(), anyString());
        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void anOrderThatCannotBePaidThisWayIsRejectedBeforeAskingTheChannel() {
        ShopOrder order = pending("202609200013", "39.90", null);

        assertThatThrownBy(() -> service.payWithPoints(BUYER, order.id())).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.payWithBalance(99L, order.id())).isInstanceOf(BusinessException.class);
        assertThat(cashPayments.confirmed()).isEmpty();
    }

    // ------------------------------------------------------------------
    // 拒绝路径
    // ------------------------------------------------------------------

    @Test
    void payingTwiceIsA409AndDebitsOnlyOnce() {
        ShopOrder order = pending("202609200003", null, 500L);
        service.payWithPoints(BUYER, order.id());

        assertThatThrownBy(() -> service.payWithPoints(BUYER, order.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能支付");
        verify(wallet).debitPoints(anyLong(), anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void pointsPaymentRespectsTheKillSwitch() {
        when(settings.allowPointsPayment()).thenReturn(false);
        ShopOrder order = pending("202609200004", null, 500L);

        assertThatThrownBy(() -> service.payWithPoints(BUYER, order.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("暂未开放");
    }

    @Test
    void anOrderWithACashOnlyLineCannotBePaidByPoints() {
        ShopOrder order = pending("202609200005", "39.90", null);

        assertThatThrownBy(() -> service.payWithPoints(BUYER, order.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不支持积分支付");
        // 扣款前就拒：钱包一分没动
        verify(wallet, never()).debitPoints(anyLong(), anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void someoneElsesOrderLooksLikeItDoesNotExist() {
        ShopOrder order = pending("202609200006", null, 500L);

        // 404 而不是 403：订单归谁不该被枚举出来
        assertThatThrownBy(() -> service.payWithPoints(99L, order.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("订单不存在");
    }

    // ------------------------------------------------------------------
    // 余额支付：与积分同一条结算链，只是扣的是现金余额
    // ------------------------------------------------------------------

    @Test
    void payingWithBalanceDebitsTheOrderTotal() {
        ShopOrder order = pending("202609200009", "39.90", null);

        OrderView paid = service.payWithBalance(BUYER, order.id());

        verify(wallet).debitBalance(eq(BUYER), eq(new BigDecimal("39.90")), eq("ORDER_PAYMENT"),
                eq(order.orderNo()), anyString());
        assertThat(paid.status()).isEqualTo(OrderStatus.PAID);
        assertThat(paid.paymentMethod()).isEqualTo(PaymentMethod.BALANCE);
    }

    @Test
    void anOrderWithAPointsOnlyLineCannotBePaidByBalance() {
        ShopOrder order = pending("202609200007", null, 500L);

        // 混着「只能积分」的行没法用余额结
        assertThatThrownBy(() -> service.payWithBalance(BUYER, order.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不支持现金支付");
    }

    @Test
    void insufficientBalancePassesThroughAsA400() {
        ShopOrder order = pending("202609200010", "39.90", null);
        org.mockito.Mockito.doThrow(new BusinessException(400, "wallet.balance_insufficient", "账户余额不足"))
                .when(wallet).debitBalance(eq(BUYER), eq(new BigDecimal("39.90")), eq("ORDER_PAYMENT"),
                        eq(order.orderNo()), anyString());

        // 余额不足是买家输得起的错误：钱包的 400 直接透传，不包成 500
        assertThatThrownBy(() -> service.payWithBalance(BUYER, order.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("余额不足");
        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(cashPayments.closed()).isEmpty();
        assertThat(notifications.published()).isEmpty();
    }
}
