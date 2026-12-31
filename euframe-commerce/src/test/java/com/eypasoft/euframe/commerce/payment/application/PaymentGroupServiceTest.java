package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.order.application.InMemoryStock;
import com.eypasoft.euframe.commerce.order.application.OrderLifecycleService;
import com.eypasoft.euframe.commerce.order.application.RecordingOrderNotifications;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.domain.EpaySigner;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroup;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroupStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.OnlinePaymentChannel;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import com.eypasoft.euframe.testsupport.PaymentTestKeys;
import com.eypasoft.euframe.user.api.WalletPayment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentGroupServiceTest {

    private static final long BUYER = 21L;
    private static final long STRANGER = 22L;
    private static final long MERCHANT_A = 11L;
    private static final long MERCHANT_B = 12L;
    private static final Instant NOW = Instant.parse("2026-10-01T08:00:00Z");
    private static final String TRADE_NO = FakeEpayClient.TRADE_NO;
    private static final EpaySettings CONFIGURED = new EpaySettings(
            true, "https://pay.example.com/", "1001",
            PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, true);

    private InMemoryOrders orders;
    private InMemoryPaymentAttempts attempts;
    private InMemoryPaymentGroups paymentGroups;
    private FakeEpayClient channel;
    private RecordingOrderNotifications notifications;
    private PaymentService service;
    private OrderLifecycleService lifecycleService;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        orders = new InMemoryOrders(clock);
        attempts = new InMemoryPaymentAttempts();
        paymentGroups = new InMemoryPaymentGroups();
        channel = new FakeEpayClient();
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.epay()).thenReturn(CONFIGURED);
        when(settings.siteUrl()).thenReturn("https://example.com");
        WalletRechargeService rechargeService = new WalletRechargeService(
                new InMemoryWalletRecharges(), channel, mock(WalletPayment.class), settings,
                TransactionOperations.withoutTransaction(), clock);
        notifications = new RecordingOrderNotifications();
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT_A, 31L);
        CashPaymentSettlement settlement = new CashPaymentSettlement(
                orders, attempts, paymentGroups, channel, settings,
                notifications.notifier(merchants), TransactionOperations.withoutTransaction(), clock);
        service = new PaymentService(
                orders, attempts, paymentGroups, settlement, settings, merchants.directory(),
                rechargeService, TransactionOperations.withoutTransaction(), clock);
        lifecycleService = createLifecycleService(orders, settlement, merchants, clock);
    }

    private OrderLifecycleService createLifecycleService(InMemoryOrders orderStore, CashPaymentSettlement settlement,
                                                         MerchantStorageStub merchants, Clock clock) {
        try {
            var ctor = OrderLifecycleService.class.getDeclaredConstructor(
                    com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort.class,
                    com.eypasoft.euframe.commerce.product.application.port.out.StockPort.class,
                    com.eypasoft.euframe.commerce.order.application.port.out.CashPaymentPort.class,
                    com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory.class,
                    com.eypasoft.euframe.commerce.order.application.OrderNotifier.class,
                    TransactionOperations.class,
                    Clock.class);
            ctor.setAccessible(true);
            return ctor.newInstance(orderStore, new InMemoryStock(), settlement, merchants.directory(),
                    notifications.notifier(merchants), TransactionOperations.withoutTransaction(), clock);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private ShopOrder cashOrder(String orderNo, long buyerId, long merchantId, String amount) {
        return orders.save(OrderTestFixtures.pendingOrder(orderNo, buyerId, merchantId,
                List.of(OrderLine.of(100L, merchantId, "周边立牌-" + orderNo, "标准款",
                        new BigDecimal(amount), null, 1)), "key-" + orderNo, NOW));
    }

    private ShopOrder pointsOnlyOrder(String orderNo, long buyerId, long merchantId, long points) {
        return orders.save(OrderTestFixtures.pendingOrder(orderNo, buyerId, merchantId,
                List.of(OrderLine.of(200L, merchantId, "积分限定徽章", "标准款",
                        null, points, 1)), "key-" + orderNo, NOW));
    }

    private Map<String, String> signedNotify(String outTradeNo, String money, String tradeNo, String status) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("pid", "1001");
        params.put("out_trade_no", outTradeNo);
        params.put("trade_no", tradeNo);
        params.put("trade_status", status);
        params.put("money", money);
        params.put("timestamp", Long.toString(Instant.now().getEpochSecond()));
        params.put("sign_type", "RSA");
        params.put("sign", EpaySigner.sign(params, PaymentTestKeys.PLATFORM_PRIVATE));
        return params;
    }

    @Test
    void multiOrderCallbackSettlesAllOrdersAtomicallyAndRecordsPerOrderShares() {
        ShopOrder first = cashOrder("202610010001", BUYER, MERCHANT_A, "39.90");
        ShopOrder second = cashOrder("202610010002", BUYER, MERCHANT_B, "60.10");

        var initiation = service.initiateBatchCash(
                BUYER, List.of(second.id(), first.id()), OnlinePaymentChannel.ALIPAY, "eypa://payment/return");

        assertThat(initiation.totalAmount()).isEqualByComparingTo("100.00");
        assertThat(initiation.orderIds()).containsExactly(first.id(), second.id());
        assertThat(initiation.payment().fields())
                .containsEntry("out_trade_no", initiation.outTradeNo())
                .containsEntry("money", "100.00")
                .containsEntry("return_url", "eypa://payment/return?groupId=" + initiation.groupId());
        assertThat(EpaySigner.verifyMessage(initiation.payment().fields(), PaymentTestKeys.MERCHANT_PUBLIC)).isTrue();

        String reply = service.handleNotify(signedNotify(initiation.outTradeNo(), "100.00", TRADE_NO, "TRADE_SUCCESS"));
        assertThat(reply).isEqualTo("success");

        PaymentGroup settledGroup = paymentGroups.findById(initiation.groupId()).orElseThrow();
        assertThat(settledGroup.status()).isEqualTo(PaymentGroupStatus.PAID);
        assertThat(settledGroup.channelTradeNo()).isEqualTo(TRADE_NO);

        ShopOrder settledFirst = orders.findById(first.id()).orElseThrow();
        ShopOrder settledSecond = orders.findById(second.id()).orElseThrow();
        assertThat(settledFirst.status()).isEqualTo(OrderStatus.PAID);
        assertThat(settledFirst.paymentMethod()).isEqualTo(PaymentMethod.CASH);
        assertThat(settledSecond.status()).isEqualTo(OrderStatus.PAID);
        assertThat(settledSecond.paymentMethod()).isEqualTo(PaymentMethod.CASH);

        // Each order gets its own PAID PaymentAttempt with its exact cash share for independent per-order refunds
        List<PaymentAttempt> firstAttempts = attempts.findByOrder(first.id());
        List<PaymentAttempt> secondAttempts = attempts.findByOrder(second.id());
        assertThat(firstAttempts).hasSize(1);
        assertThat(firstAttempts.getFirst().status()).isEqualTo(PaymentAttemptStatus.PAID);
        assertThat(firstAttempts.getFirst().amount()).isEqualByComparingTo("39.90");
        assertThat(firstAttempts.getFirst().channelTradeNo()).isEqualTo(TRADE_NO);
        assertThat(secondAttempts).hasSize(1);
        assertThat(secondAttempts.getFirst().status()).isEqualTo(PaymentAttemptStatus.PAID);
        assertThat(secondAttempts.getFirst().amount()).isEqualByComparingTo("60.10");
        assertThat(secondAttempts.getFirst().channelTradeNo()).isEqualTo(TRADE_NO);
    }

    @Test
    void duplicateCallbackIsIdempotentNoOp() {
        ShopOrder first = cashOrder("202610010011", BUYER, MERCHANT_A, "25.00");
        ShopOrder second = cashOrder("202610010012", BUYER, MERCHANT_B, "35.00");
        var initiation = service.initiateBatchCash(BUYER, List.of(first.id(), second.id()), OnlinePaymentChannel.WECHAT, null);
        Map<String, String> notify = signedNotify(initiation.outTradeNo(), "60.00", TRADE_NO, "TRADE_SUCCESS");

        assertThat(service.handleNotify(notify)).isEqualTo("success");
        int eventsAfterFirst = orders.findEvents(first.id()).size();
        int notificationsAfterFirst = notifications.published().size();

        assertThat(service.handleNotify(notify)).isEqualTo("success");
        assertThat(attempts.findByOrder(first.id())).hasSize(1);
        assertThat(attempts.findByOrder(second.id())).hasSize(1);
        assertThat(orders.findEvents(first.id())).hasSize(eventsAfterFirst);
        assertThat(notifications.published()).hasSize(notificationsAfterFirst);
    }

    @Test
    void amountMismatchIsRejectedOnCallbackAndSync() {
        ShopOrder first = cashOrder("202610010021", BUYER, MERCHANT_A, "40.00");
        ShopOrder second = cashOrder("202610010022", BUYER, MERCHANT_B, "60.00");
        var initiation = service.initiateBatchCash(BUYER, List.of(first.id(), second.id()), OnlinePaymentChannel.ALIPAY, null);

        String reply = service.handleNotify(signedNotify(initiation.outTradeNo(), "99.99", TRADE_NO, "TRADE_SUCCESS"));
        assertThat(reply).isEqualTo("fail");
        assertThat(paymentGroups.findById(initiation.groupId()).orElseThrow().status()).isEqualTo(PaymentGroupStatus.CREATED);
        assertThat(orders.findById(first.id()).orElseThrow().status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(orders.findById(second.id()).orElseThrow().status()).isEqualTo(OrderStatus.PENDING_PAYMENT);

        channel.paid(initiation.outTradeNo(), "50.00");
        assertThatThrownBy(() -> service.syncPaymentGroup(BUYER, initiation.groupId()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(502));
        assertThat(orders.findById(first.id()).orElseThrow().status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(orders.findById(second.id()).orElseThrow().status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void cancellingOneOrderInvalidatesUnpaidGroupAndPreventsStaleSettlement() {
        ShopOrder first = cashOrder("202610010031", BUYER, MERCHANT_A, "30.00");
        ShopOrder second = cashOrder("202610010032", BUYER, MERCHANT_B, "70.00");
        var initiation = service.initiateBatchCash(BUYER, List.of(first.id(), second.id()), OnlinePaymentChannel.ALIPAY, null);

        lifecycleService.cancelByBuyer(BUYER, first.id());

        PaymentGroup cancelledGroup = paymentGroups.findById(initiation.groupId()).orElseThrow();
        assertThat(cancelledGroup.status()).isEqualTo(PaymentGroupStatus.CANCELLED);
        assertThat(cancelledGroup.cancelledAt()).isEqualTo(NOW);

        // Even if a stale gateway callback arrives for the invalidated group, neither order becomes PAID
        String reply = service.handleNotify(signedNotify(initiation.outTradeNo(), "100.00", TRADE_NO, "TRADE_SUCCESS"));
        assertThat(reply).isEqualTo("success");
        assertThat(paymentGroups.findById(initiation.groupId()).orElseThrow().status()).isEqualTo(PaymentGroupStatus.UNAPPLIED);
        assertThat(orders.findById(first.id()).orElseThrow().status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(orders.findById(second.id()).orElseThrow().status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(attempts.findByOrder(second.id())).isEmpty();
    }

    @Test
    void rejectsPointsOnlyOrdersStrangerOrdersAndDuplicates() {
        ShopOrder cash = cashOrder("202610010041", BUYER, MERCHANT_A, "20.00");
        ShopOrder pointsOnly = pointsOnlyOrder("202610010042", BUYER, MERCHANT_B, 500L);
        ShopOrder strangerOrder = cashOrder("202610010043", STRANGER, MERCHANT_B, "20.00");

        assertThatThrownBy(() -> service.initiateBatchCash(
                BUYER, List.of(cash.id(), pointsOnly.id()), OnlinePaymentChannel.ALIPAY, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(400);
                    assertThat(ex.getMessage()).contains("不支持现金支付");
                });

        assertThatThrownBy(() -> service.initiateBatchCash(
                BUYER, List.of(cash.id(), strangerOrder.id()), OnlinePaymentChannel.ALIPAY, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(404));

        assertThatThrownBy(() -> service.initiateBatchCash(
                BUYER, List.of(cash.id(), cash.id()), OnlinePaymentChannel.ALIPAY, null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(400));
    }

    @Test
    void syncPaymentGroupSettlesAllOrdersWhenGatewayConfirmsPayment() {
        ShopOrder first = cashOrder("202610010051", BUYER, MERCHANT_A, "19.90");
        ShopOrder second = cashOrder("202610010052", BUYER, MERCHANT_B, "20.10");
        var initiation = service.initiateBatchCash(BUYER, List.of(first.id(), second.id()), OnlinePaymentChannel.WECHAT, null);

        channel.paid(initiation.outTradeNo(), "40.00");

        var synced = service.syncPaymentGroup(BUYER, initiation.groupId());
        assertThat(synced.status()).isEqualTo(PaymentGroupStatus.PAID);
        assertThat(synced.paidAt()).isEqualTo(NOW);
        assertThat(synced.orders()).extracting(o -> o.status())
                .containsExactly(OrderStatus.PAID, OrderStatus.PAID);
    }

    @Test
    void initiateBatchCashDeduplicatesOpenGroupQueriesAndCancelsCrowdedOutGroups() {
        ShopOrder first = cashOrder("202610010061", BUYER, MERCHANT_A, "15.00");
        ShopOrder second = cashOrder("202610010062", BUYER, MERCHANT_B, "25.00");
        ShopOrder third = cashOrder("202610010063", BUYER, MERCHANT_A, "35.00");
        List<Long> ids = List.of(first.id(), second.id(), third.id());

        var g1 = service.initiateBatchCash(BUYER, ids, OnlinePaymentChannel.ALIPAY, null);
        var g2 = service.initiateBatchCash(BUYER, ids, OnlinePaymentChannel.ALIPAY, null);
        // g1 spans 3 orders, but Epay should only be queried once for g1
        assertThat(channel.queried()).containsExactly(g1.outTradeNo());

        var g3 = service.initiateBatchCash(BUYER, ids, OnlinePaymentChannel.ALIPAY, null);
        var g4 = service.initiateBatchCash(BUYER, ids, OnlinePaymentChannel.ALIPAY, null);

        // Opening a 4th group crowds out g1 (MAX_OPEN_ATTEMPTS = 3) while keeping g2, g3, g4 open
        assertThat(paymentGroups.findById(g1.groupId()).orElseThrow().status())
                .isEqualTo(PaymentGroupStatus.CANCELLED);
        assertThat(paymentGroups.findById(g2.groupId()).orElseThrow().status())
                .isEqualTo(PaymentGroupStatus.CREATED);
        assertThat(paymentGroups.findById(g3.groupId()).orElseThrow().status())
                .isEqualTo(PaymentGroupStatus.CREATED);
        assertThat(paymentGroups.findById(g4.groupId()).orElseThrow().status())
                .isEqualTo(PaymentGroupStatus.CREATED);
        // Total queries: g1 (1) + g2,g1 (2) + g3,g2,g1 (3) = 6 (never multiplied by 3 orders)
        assertThat(channel.queries()).isEqualTo(6);

        // Settling g4 cancels g2 and g3 and leaves each order with one PAID attempt
        assertThat(service.handleNotify(signedNotify(g4.outTradeNo(), "75.00", TRADE_NO, "TRADE_SUCCESS")))
                .isEqualTo("success");
        assertThat(paymentGroups.findById(g2.groupId()).orElseThrow().status())
                .isEqualTo(PaymentGroupStatus.CANCELLED);
        assertThat(paymentGroups.findById(g3.groupId()).orElseThrow().status())
                .isEqualTo(PaymentGroupStatus.CANCELLED);

        // A second callback with a different tradeNo appends duplicate-receipt events on all member orders
        assertThat(service.handleNotify(signedNotify(g4.outTradeNo(), "75.00", "TRADE_SECOND_001", "TRADE_SUCCESS")))
                .isEqualTo("success");
        for (Long id : ids) {
            assertThat(orders.findEvents(id)).hasSize(2);
        }
    }
}
