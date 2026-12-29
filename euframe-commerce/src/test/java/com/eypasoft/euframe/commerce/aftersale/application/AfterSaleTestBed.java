package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.testsupport.PaymentTestKeys;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.order.application.InMemoryStock;
import com.eypasoft.euframe.commerce.order.application.OrderNotifier;
import com.eypasoft.euframe.commerce.order.application.RecordingOrderNotifications;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.FakeEpayClient;
import com.eypasoft.euframe.commerce.payment.application.InMemoryPaymentAttempts;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import com.eypasoft.euframe.user.api.WalletPayment;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 售后用例的试验台：真实的服务、流程与退款执行，接在内存存储、通道桩与钱包 mock 上。
 *
 * <p>一张单两件同款（单价 39.90 元或 400 积分），总额 79.80 元或 800 积分。
 * 时钟可以拨：期限、超时推进这类用例要让时间往前走。</p>
 */
final class AfterSaleTestBed {

    static final long MERCHANT = 11L;
    static final long SHOPKEEPER = 31L;
    static final long BUYER = 21L;
    static final long OTHER_BUYER = 22L;
    static final long ADMIN = 1L;
    static final long SKU = 7L;
    static final Instant START = Instant.parse("2026-10-01T08:00:00Z");
    static final BigDecimal ORDER_AMOUNT = new BigDecimal("79.80");
    static final long ORDER_POINTS = 800L;
    static final Consignee RETURN_ADDRESS = new Consignee("售后部", "0571-88880000", "浙江省", "杭州市", "余杭区",
            "文一西路 1 号 3 号仓", null);

    final MovableClock clock = new MovableClock(START);
    final InMemoryOrders orders = new InMemoryOrders(clock);
    final InMemoryPaymentAttempts attempts = new InMemoryPaymentAttempts();
    final InMemoryAfterSales afterSales = new InMemoryAfterSales(orders);
    final InMemoryRefunds refunds = new InMemoryRefunds(attempts);
    final InMemoryReturnAddresses returnAddresses = new InMemoryReturnAddresses();
    final InMemoryStock stock = new InMemoryStock();
    final WalletPayment wallet = mock(WalletPayment.class);
    final FakeEpayClient epay = new FakeEpayClient();
    final RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
    final RecordingOrderNotifications notifications = new RecordingOrderNotifications();
    final InMemoryAfterSaleEvidenceMedia evidenceMedia = new InMemoryAfterSaleEvidenceMedia();
    final MerchantStorageStub merchants;
    final RefundExecutor executor;
    final AfterSaleWorkflow workflow;
    final BuyerAfterSaleService buyer;
    final MerchantAfterSaleService merchant;
    final MerchantReturnAddressService returnAddressSettings;
    final AfterSaleArbitrationService platform;

    private final AtomicInteger orderSequence = new AtomicInteger();

    AfterSaleTestBed() {
        this(MerchantStatus.ACTIVE);
    }

    AfterSaleTestBed(MerchantStatus shopStatus) {
        merchants = new MerchantStorageStub(MERCHANT, SHOPKEEPER, shopStatus);
        channelConfigured(true);
        stock.setStock(SKU, 10);
        // 店铺默认填好了退货地址；测「没设地址」的用例自己清掉
        returnAddresses.save(MERCHANT, RETURN_ADDRESS);
        OrderNotifier notifier = notifications.notifier(merchants);
        TransactionOperations transactions = TransactionOperations.withoutTransaction();
        executor = new RefundExecutor(afterSales, refunds, orders, attempts, stock, wallet, epay, settings, notifier,
                transactions, clock);
        workflow = new AfterSaleWorkflow(afterSales, orders, returnAddresses, executor, notifier, transactions,
                clock, merchants.directory(), evidenceMedia);
        AfterSaleViewAssembler views = new AfterSaleViewAssembler(afterSales, refunds, orders, attempts,
                merchants.directory(), evidenceMedia);
        buyer = new BuyerAfterSaleService(afterSales, orders, workflow, views, notifier, evidenceMedia, clock);
        merchant = new MerchantAfterSaleService(afterSales, orders, merchants.workspace(), workflow, views);
        returnAddressSettings = new MerchantReturnAddressService(returnAddresses, merchants.workspace());
        platform = new AfterSaleArbitrationService(afterSales, refunds, orders, workflow, executor, views);
    }

    void channelConfigured(boolean configured) {
        when(settings.epay()).thenReturn(configured
                ? new EpaySettings(true, "https://pay.example.com", "1001", PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, true)
                : new EpaySettings(false, "", "", PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, true));
    }

    /** 已付款、还没发货的单。现金付的同时记下结清它的那笔收款。 */
    ShopOrder paidOrder(PaymentMethod method) {
        String orderNo = "20261001" + String.format("%04d", orderSequence.incrementAndGet());
        ShopOrder order = OrderTestFixtures.pendingOrder(orderNo, BUYER, MERCHANT,
                List.of(OrderLine.of(100L, SKU, "亚克力立牌", "标准款", new BigDecimal("39.90"), 400L, 2)),
                "key-" + orderNo, clock.instant());
        order.markPaid(method, clock.instant());
        ShopOrder saved = orders.save(order);
        if (method == PaymentMethod.CASH) {
            PaymentAttempt receipt = PaymentAttempt.create(orderNo + "-a1b2c3d4", saved.id(), saved.totalAmount());
            receipt.settle(FakeEpayClient.TRADE_NO, Map.of("trade_status", "TRADE_SUCCESS"), clock.instant());
            attempts.save(receipt);
        }
        return saved;
    }

    ShopOrder shippedOrder(PaymentMethod method) {
        ShopOrder order = paidOrder(method);
        order.ship("顺丰速运", "SF1001", null, clock.instant());
        return orders.save(order);
    }

    ShopOrder fulfilledOrder(PaymentMethod method) {
        ShopOrder order = shippedOrder(method);
        order.confirmReceipt(clock.instant());
        return orders.save(order);
    }

    ShopOrder order(long orderId) {
        return orders.findById(orderId).orElseThrow();
    }

    /** 可以往前拨的时钟。 */
    static final class MovableClock extends Clock {

        private Instant now;

        MovableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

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
            return now;
        }
    }
}
