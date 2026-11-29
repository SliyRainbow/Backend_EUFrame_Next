package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.testsupport.PaymentTestKeys;

import com.eypasoft.euframe.common.model.OnlinePaymentChannel;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.order.application.RecordingOrderNotifications;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort.Event;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient;
import com.eypasoft.euframe.commerce.payment.domain.EpaySigner;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import com.eypasoft.euframe.user.api.WalletPayment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentServiceTest {

    private static final long BUYER = 21L;
    private static final long STRANGER = 22L;
    private static final long MERCHANT = 11L;
    private static final long SHOP_OWNER = 31L;
    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");
    private static final String KEY = "test-merchant-key";
    private static final String TRADE_NO = FakeEpayClient.TRADE_NO;
    private static final EpaySettings CONFIGURED =
            new EpaySettings(true, "https://pay.example.com/", "1001", PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, true);

    private InMemoryOrders orders;
    private InMemoryPaymentAttempts attempts;
    private InMemoryWalletRecharges recharges;
    private FakeEpayClient channel;
    private WalletPayment wallet;
    private RuntimeSettingsProvider settings;
    private RecordingOrderNotifications notifications;
    private WalletRechargeService rechargeService;
    private PaymentService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        orders = new InMemoryOrders(clock);
        attempts = new InMemoryPaymentAttempts();
        recharges = new InMemoryWalletRecharges();
        channel = new FakeEpayClient();
        wallet = mock(WalletPayment.class);
        settings = mock(RuntimeSettingsProvider.class);
        when(settings.epay()).thenReturn(CONFIGURED);
        when(settings.siteUrl()).thenReturn("https://example.com");
        rechargeService = new WalletRechargeService(recharges, channel, wallet, settings,
                TransactionOperations.withoutTransaction(), clock);
        notifications = new RecordingOrderNotifications();
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, SHOP_OWNER);
        CashPaymentSettlement settlement = new CashPaymentSettlement(orders, attempts, channel, settings,
                notifications.notifier(merchants), TransactionOperations.withoutTransaction(), clock);
        service = new PaymentService(orders, attempts, settlement, settings, merchants.directory(), rechargeService,
                TransactionOperations.withoutTransaction());
    }

    private ShopOrder pendingOrder(String cash, Long points) {
        return orders.save(OrderTestFixtures.pendingOrder("202609200001", BUYER, MERCHANT,
                List.of(OrderLine.of(100L, 1L, "亚克力立牌", "标准款",
                        cash == null ? null : new BigDecimal(cash), points, 1)), "key-1", NOW));
    }

    private ShopOrder cashOrder() {
        return pendingOrder("39.90", null);
    }

    private ShopOrder orderOf(ShopOrder order) {
        return orders.findById(order.id()).orElseThrow();
    }

    /** 造一份签名合法的支付成功通知。 */
    private Map<String, String> signedNotify(String payNo, String money) {
        return signedNotify(payNo, money, TRADE_NO, "TRADE_SUCCESS");
    }

    private Map<String, String> signedNotify(String payNo, String money, String tradeNo, String status) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("pid", "1001");
        params.put("out_trade_no", payNo);
        params.put("trade_no", tradeNo);
        params.put("trade_status", status);
        params.put("money", money);
        params.put("timestamp", Long.toString(java.time.Instant.now().getEpochSecond()));
        params.put("sign_type", "RSA");
        params.put("sign", EpaySigner.sign(params, PaymentTestKeys.PLATFORM_PRIVATE));
        params.put("sign_type", "RSA");
        return params;
    }

    private PaymentAttempt attempt(String payNo) {
        return attempts.findByPayNo(payNo).orElseThrow();
    }

    // ------------------------------------------------------------------
    // 发起
    // ------------------------------------------------------------------

    @Test
    void disabledOrMissingChannelsCannotCreatePaymentAttempts() {
        ShopOrder order = cashOrder();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.initiateCash(BUYER, order.id(), null))
                .isInstanceOf(com.eypasoft.euframe.common.exception.BusinessException.class);
        when(settings.epay()).thenReturn(new EpaySettings(true, "https://pay.example.com", "1001",
                PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, false));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.WECHAT))
                .isInstanceOf(com.eypasoft.euframe.common.exception.BusinessException.class);
        assertThat(attempts.findByOrder(order.id())).isEmpty();
    }

    @Test
    void initiatingCreatesAnAttemptAndASignedPostForm() {
        ShopOrder order = cashOrder();

        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);

        assertThat(initiation.payNo()).startsWith(order.orderNo() + "-");
        // 网关末尾的斜杠不会拼出 //api/pay/submit
        assertThat(initiation.payment().action()).isEqualTo("https://pay.example.com/api/pay/submit");
        assertThat(initiation.payment().method()).isEqualTo("POST");
        assertThat(initiation.payment().fields()).containsEntry("out_trade_no", initiation.payNo())
                .containsEntry("money", "39.90").containsEntry("sign_type", "RSA").containsEntry("type", "alipay");
        assertThat(EpaySigner.verifyMessage(initiation.payment().fields(), PaymentTestKeys.MERCHANT_PUBLIC)).isTrue();
        assertThat(initiation.payment().fields()).doesNotContainValue(PaymentTestKeys.MERCHANT_PRIVATE);
        // 开链接时锁了订单行：与落账、取消、并发的第二次发起排队
        assertThat(orders.lockedOrderIds()).contains(order.id());
        // 第一次发起没有旧链接要核实
        assertThat(channel.queries()).isZero();
    }

    @Test
    void everyInitiationOpensAFreshLinkAndTheOldOneStillCounts() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation first = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        PaymentService.CashPaymentInitiation second = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);

        // 易支付同一个 out_trade_no 只收一次下单：再点「去支付」必须换单号，否则通道拒收
        assertThat(second.payNo()).isNotEqualTo(first.payNo());
        // 开新链接之前问过通道：旧链接还没付
        assertThat(channel.queried()).containsExactly(first.payNo());

        // 扫了第一个码、回头又点了一次支付，最后在第一个码上付了款：照样结清
        assertThat(service.handleNotify(signedNotify(first.payNo(), "39.90"))).isEqualTo("success");
        assertThat(orderOf(order).status()).isEqualTo(OrderStatus.PAID);
        // 其余链接随即关闭：之后在上面付的钱记成待退款，不会再结算一次
        assertThat(attempt(second.payNo()).status()).isEqualTo(PaymentAttemptStatus.CLOSED);
    }

    @Test
    void anOldLinkAlreadyPaidIsSettledInsteadOfOpeningAnother() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation first = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        // 付完了、通知还在路上，买家又点了一次「去支付」
        channel.paid(first.payNo(), "39.90");

        assertThatThrownBy(() -> service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(409))
                .hasMessageContaining("已支付");
        // 不开第二个链接：否则买家会为同一张单付两次钱
        assertThat(attempts.ofOrder(order.id())).hasSize(1);
        assertThat(orderOf(order).status()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void noNewLinkWhileTheOldOneCannotBeChecked() {
        ShopOrder order = cashOrder();
        service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        channel.goesDown();

        // 查不到旧链接付没付，就不开新的：宁可让买家稍后再试，也不冒两次付款的险
        assertThatThrownBy(() -> service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(502));
        assertThat(attempts.ofOrder(order.id())).hasSize(1);
    }

    @Test
    void onlyTheLatestFewLinksStayOpen() {
        ShopOrder order = cashOrder();
        List<String> payNos = new ArrayList<>();
        for (int i = 0; i <= PaymentService.MAX_OPEN_ATTEMPTS; i++) {
            payNos.add(service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY).payNo());
        }

        // 每次发起都要逐一核实旧链接：留得越多查得越多，所以最早的被挤掉
        assertThat(attempts.findOpenByOrder(order.id())).hasSize(PaymentService.MAX_OPEN_ATTEMPTS);
        assertThat(attempt(payNos.getFirst()).status()).isEqualTo(PaymentAttemptStatus.CLOSED);
    }

    @Test
    void moneyPaidOnACrowdedOutLinkStillSettlesThePendingOrder() {
        ShopOrder order = cashOrder();
        String oldest = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY).payNo();
        for (int i = 0; i < PaymentService.MAX_OPEN_ATTEMPTS; i++) {
            service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        }

        // 被挤掉只是不再主动核对：钱是按订单金额收的，订单还待付就照样结清
        service.handleNotify(signedNotify(oldest, "39.90"));

        assertThat(orderOf(order).status()).isEqualTo(OrderStatus.PAID);
        assertThat(attempt(oldest).status()).isEqualTo(PaymentAttemptStatus.PAID);
        assertThat(attempts.findOpenByOrder(order.id())).isEmpty();
    }

    @Test
    void initiatingWithoutConfigurationIsA503() {
        when(settings.epay()).thenReturn(new EpaySettings(false, "", "", PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, true));
        ShopOrder order = cashOrder();

        assertThatThrownBy(() -> service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("暂未配置");
    }

    @Test
    void aPlainHttpGatewayCountsAsNotConfigured() {
        // 生产网关必须使用 HTTPS。
        when(settings.epay()).thenReturn(new EpaySettings(true, "http://pay.example.com", "1001",
                PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, true));
        ShopOrder order = cashOrder();

        assertThatThrownBy(() -> service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("暂未配置");
        assertThat(service.handleNotify(signedNotify("any", "39.90"))).isEqualTo("fail");
    }

    @Test
    void anOrderWithAPointsOnlyLineCannotBePaidByCash() {
        ShopOrder order = pendingOrder(null, 500L);

        assertThatThrownBy(() -> service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不支持现金支付");
    }

    @Test
    void aCancelledOrderCannotStartACashPayment() {
        ShopOrder order = cashOrder();
        order.cancel("买家主动取消", NOW);
        orders.save(order);

        assertThatThrownBy(() -> service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能支付");
        assertThat(attempts.ofOrder(order.id())).isEmpty();
    }

    @Test
    void someoneElsesOrderLooksLikeItDoesNotExist() {
        ShopOrder order = cashOrder();

        assertThatThrownBy(() -> service.initiateCash(STRANGER, order.id(), OnlinePaymentChannel.ALIPAY))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("订单不存在");
        assertThatThrownBy(() -> service.syncCashPayment(STRANGER, order.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("订单不存在");
    }

    // ------------------------------------------------------------------
    // 异步通知
    // ------------------------------------------------------------------

    @Test
    void aDifferentChannelCannotBeSettledByTheCurrentGatewaysCallbackOrQuery() {
        ShopOrder order = cashOrder();
        var initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        PaymentAttempt original = attempt(initiation.payNo());
        attempts.save(PaymentAttempt.rehydrate(original.id(), original.payNo(), original.orderId(), "ALIPAY",
                original.amount(), original.status(), null, null, 0, null));

        assertThat(service.handleNotify(signedNotify(original.payNo(), "39.90"))).isEqualTo("fail");
        assertThatThrownBy(() -> service.syncCashPayment(BUYER, order.id()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("尚未接入查单");
        assertThat(channel.queries()).isZero();
        assertThat(orderOf(order).status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(attempt(original.payNo()).notifyCount()).isZero();
    }

    @Test
    void aValidNotifySettlesTheOrder() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);

        String answer = service.handleNotify(signedNotify(initiation.payNo(), "39.90"));

        assertThat(answer).isEqualTo("success");
        ShopOrder settled = orderOf(order);
        assertThat(settled.status()).isEqualTo(OrderStatus.PAID);
        assertThat(settled.paymentMethod()).isEqualTo(PaymentMethod.CASH);
        // 尝试已置 PAID，渠道流水号与原始报文都留了
        PaymentAttempt attempt = attempt(initiation.payNo());
        assertThat(attempt.status()).isEqualTo(PaymentAttemptStatus.PAID);
        assertThat(attempt.channelTradeNo()).isEqualTo(TRADE_NO);
        assertThat(attempt.rawNotify()).containsEntry("trade_status", "TRADE_SUCCESS");
        // 店主该发货了
        assertThat(notifications.eventsFor(SHOP_OWNER)).containsExactly(Event.MERCHANT_ORDER_PAID);
    }

    @Test
    void aBadSignatureWritesNothing() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        Map<String, String> params = signedNotify(initiation.payNo(), "39.90");
        params.put("money", "0.01"); // 签名之后改金额：验签必须失败

        String answer = service.handleNotify(params);

        assertThat(answer).isEqualTo("fail");
        assertThat(orderOf(order).status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(attempt(initiation.payNo()).notifyCount()).isZero();
    }

    @Test
    void aNotifyFromAnotherMerchantAccountIsRejected() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        Map<String, String> params = new LinkedHashMap<>(signedNotify(initiation.payNo(), "39.90"));
        params.put("pid", "9999");
        params.put("timestamp", Long.toString(java.time.Instant.now().getEpochSecond()));
        params.put("sign_type", "RSA");
        params.put("sign", EpaySigner.sign(params, PaymentTestKeys.PLATFORM_PRIVATE));

        assertThat(service.handleNotify(params)).isEqualTo("fail");
        assertThat(orderOf(order).status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void aMismatchedAmountIsRecordedButNotSettled() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);

        String answer = service.handleNotify(signedNotify(initiation.payNo(), "0.01"));

        // 金额对不上：留证（报文+计数）但不结算
        assertThat(answer).isEqualTo("fail");
        PaymentAttempt attempt = attempt(initiation.payNo());
        assertThat(attempt.isOpen()).isTrue();
        assertThat(attempt.notifyCount()).isEqualTo(1);
        assertThat(attempt.rawNotify()).containsEntry("money", "0.01");
        assertThat(orderOf(order).status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void aNotYetSuccessfulTradeIsAcknowledgedButNotSettled() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);

        String answer = service.handleNotify(signedNotify(initiation.payNo(), "39.90", "T0", "TRADE_NOTPAY"));

        assertThat(answer).isEqualTo("success");
        assertThat(attempt(initiation.payNo()).isOpen()).isTrue();
        assertThat(orderOf(order).status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void aDuplicateNotifyIsAcknowledgedWithoutSettlingTwice() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        service.handleNotify(signedNotify(initiation.payNo(), "39.90"));

        // 渠道重发：直接确认，不重复结算、不多留事件
        String answer = service.handleNotify(signedNotify(initiation.payNo(), "39.90"));

        assertThat(answer).isEqualTo("success");
        assertThat(orders.findEvents(order.id())).hasSize(1);
    }

    @Test
    void aSecondTradeOnTheSamePayNoIsFlaggedForRefundNotSettledAgain() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        service.handleNotify(signedNotify(initiation.payNo(), "39.90"));

        // 个别易支付实现允许同一单号重复下单：同一个链接又成交了一笔，流水号不同
        String answer = service.handleNotify(
                signedNotify(initiation.payNo(), "39.90", "T-SECOND", "TRADE_SUCCESS"));

        assertThat(answer).isEqualTo("success");
        assertThat(service.handleNotify(signedNotify(initiation.payNo(), "39.90", "T-SECOND", "TRADE_SUCCESS"))).isEqualTo("success");
        assertThat(orders.findEvents(order.id())).filteredOn(event -> event.note() != null && event.note().contains("T-SECOND")).hasSize(1);
        // 已记的那笔不被改写、订单只结算一次；第二笔记进订单事件，等人工按流水号退回
        assertThat(attempt(initiation.payNo()).channelTradeNo()).isEqualTo(TRADE_NO);
        assertThat(orders.findEvents(order.id()))
                .filteredOn(event -> event.from() == OrderStatus.PENDING_PAYMENT).hasSize(1);
        assertThat(orders.findEvents(order.id()))
                .anySatisfy(event -> assertThat(event.note()).contains("T-SECOND").contains("需退款"));
        // 买家知道多付的那笔会退回；按流水号去重，与第一笔各算各的
        assertThat(notifications.published()).filteredOn(notice -> notice.event() == Event.ORDER_PAYMENT_UNAPPLIED)
                .singleElement().satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(BUYER);
                    assertThat(notice.details()).containsEntry("tradeNo", "T-SECOND").containsEntry("amount", "39.90");
                    assertThat(notice.dedupeKey()).endsWith(":T-SECOND");
                });
    }

    @Test
    void aStrayNotifyAfterPaymentKeepsTheReceiptIntact() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        service.handleNotify(signedNotify(initiation.payNo(), "39.90"));

        // 收款之后又来一条金额不对的通知：计数，但收款报文是对账与退款的凭证，不能被盖掉
        assertThat(service.handleNotify(signedNotify(initiation.payNo(), "0.01", TRADE_NO, "TRADE_SUCCESS")))
                .isEqualTo("fail");

        PaymentAttempt paid = attempt(initiation.payNo());
        assertThat(paid.status()).isEqualTo(PaymentAttemptStatus.PAID);
        assertThat(paid.rawNotify()).containsEntry("money", "39.90");
        assertThat(paid.notifyCount()).isEqualTo(2);
    }

    @Test
    void aLateNotifyForACancelledOrderIsRecordedForRefundAndDoesNotResurrectIt() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        // 取消时关掉了进行中的支付，买家却还在旧支付页付了款
        order.cancel("超时未支付，系统自动取消", NOW);
        orders.save(order);
        PaymentAttempt closed = attempt(initiation.payNo());
        closed.close();
        attempts.save(closed);

        String answer = service.handleNotify(signedNotify(initiation.payNo(), "39.90"));

        // 钱到了就要记下来（否则通道永远重发、钱永远记不下），但订单不复活——库存可能已给了别人
        assertThat(answer).isEqualTo("success");
        assertThat(orderOf(order).status()).isEqualTo(OrderStatus.CANCELLED);
        PaymentAttempt unapplied = attempt(initiation.payNo());
        assertThat(unapplied.status()).isEqualTo(PaymentAttemptStatus.UNAPPLIED);
        assertThat(unapplied.channelTradeNo()).isEqualTo(TRADE_NO);
        assertThat(unapplied.paidAt()).isEqualTo(NOW);
        assertThat(orders.findEvents(order.id()))
                .anySatisfy(event -> assertThat(event.note()).contains("订单已取消").contains("需退款"));
        assertThat(notifications.eventsFor(BUYER)).containsExactly(Event.ORDER_PAYMENT_UNAPPLIED);
        assertThat(notifications.eventsFor(SHOP_OWNER)).isEmpty();
    }

    @Test
    void cashArrivingAfterTheOrderWasPaidByBalanceIsRecordedForRefund() {
        // 开发库里真实发生过的一幕：先扫了码没付，改用余额付清，再回去把码付了
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        order.markPaid(PaymentMethod.BALANCE, NOW);
        orders.save(order);

        String answer = service.handleNotify(signedNotify(initiation.payNo(), "39.90"));

        assertThat(answer).isEqualTo("success");
        ShopOrder paid = orderOf(order);
        assertThat(paid.status()).isEqualTo(OrderStatus.PAID);
        assertThat(paid.paymentMethod()).isEqualTo(PaymentMethod.BALANCE);
        assertThat(attempt(initiation.payNo()).status()).isEqualTo(PaymentAttemptStatus.UNAPPLIED);
        assertThat(orders.findEvents(order.id()))
                .anySatisfy(event -> assertThat(event.note()).contains("订单此前已付清").contains("需退款"));
    }

    // ------------------------------------------------------------------
    // 主动补单
    // ------------------------------------------------------------------

    @Test
    void syncSettlesWhenTheChannelSaysPaid() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        channel.everythingPaid("39.90");

        OrderView synced = service.syncCashPayment(BUYER, order.id());

        assertThat(synced.status()).isEqualTo(OrderStatus.PAID);
        assertThat(synced.paymentMethod()).isEqualTo(PaymentMethod.CASH);
        assertThat(attempt(initiation.payNo()).status()).isEqualTo(PaymentAttemptStatus.PAID);
    }

    @Test
    void syncChecksEveryLinkTheBuyerMightHavePaid() {
        ShopOrder order = cashOrder();
        String first = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY).payNo();
        service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        // 付的是第一个链接，不是最新的那个
        channel.paid(first, "39.90");

        OrderView synced = service.syncCashPayment(BUYER, order.id());

        assertThat(synced.status()).isEqualTo(OrderStatus.PAID);
        assertThat(attempt(first).status()).isEqualTo(PaymentAttemptStatus.PAID);
    }

    @Test
    void syncLeavesTheOrderAloneWhenUnpaid() {
        ShopOrder order = cashOrder();
        service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);

        assertThat(service.syncCashPayment(BUYER, order.id()).status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(service.syncCashPayment(BUYER, order.id()).status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void syncWithoutAnyCashAttemptDoesNotQueryTheChannel() {
        ShopOrder order = cashOrder();

        assertThat(service.syncCashPayment(BUYER, order.id()).status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(channel.queries()).isZero();
    }

    @Test
    void syncRejectsAnIncorrectAmountWithoutSettling() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        channel.answerEverything(new EpayClient.EpayOrderQueryResult(true, "T1", Map.of("money", "0.01")));

        assertThatThrownBy(() -> service.syncCashPayment(BUYER, order.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("金额校验失败");
        assertThat(attempt(initiation.payNo()).isOpen()).isTrue();
        assertThat(orderOf(order).status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void syncPreservesNullableGatewayEvidenceAndDuplicateSyncDoesNotSettleAgain() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        var raw = new LinkedHashMap<String, Object>();
        raw.put("money", "39.90");
        raw.put("param", null);
        channel.answerEverything(new EpayClient.EpayOrderQueryResult(true, "T1", raw));

        service.syncCashPayment(BUYER, order.id());
        service.syncCashPayment(BUYER, order.id());

        assertThat(attempt(initiation.payNo()).rawNotify()).containsEntry("param", null);
        // 收过钱的尝试不再查单
        assertThat(channel.queries()).isEqualTo(1);
        assertThat(orders.findEvents(order.id()))
                .filteredOn(event -> event.to() == OrderStatus.PAID).hasSize(1);
    }

    @Test
    void syncFindsCashPaidOnAClosedAttemptAndRecordsItForRefund() {
        ShopOrder order = cashOrder();
        PaymentService.CashPaymentInitiation initiation = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.ALIPAY);
        order.markPaid(PaymentMethod.BALANCE, NOW);
        orders.save(order);
        PaymentAttempt closed = attempt(initiation.payNo());
        closed.close();
        attempts.save(closed);
        channel.everythingPaid("39.90");

        service.syncCashPayment(BUYER, order.id());
        service.syncCashPayment(BUYER, order.id());

        assertThat(attempt(initiation.payNo()).status()).isEqualTo(PaymentAttemptStatus.UNAPPLIED);
        assertThat(orders.findEvents(order.id())).filteredOn(event -> event.note() != null
                && event.note().contains("需退款")).hasSize(1);
    }

    // ------------------------------------------------------------------
    // 通知路由：同一个入口服务订单支付与余额充值两种单
    // ------------------------------------------------------------------

    @Test
    void aNotifyForARechargePayNoRoutesToTheRechargeBranch() {
        // 充值单由 WalletRechargeService 建（R 前缀单号），通知走同一个入口进来
        var initiation = rechargeService.initiate(BUYER, new BigDecimal("50.00"), OnlinePaymentChannel.ALIPAY);

        String answer = service.handleNotify(signedNotify(initiation.payNo(), "50.00"));

        // 按单号路由到充值分支：入账经钱包契约，幂等键是充值单号
        assertThat(answer).isEqualTo("success");
        verify(wallet).creditBalance(eq(BUYER), eq(new BigDecimal("50.00")), eq("WALLET_RECHARGE"),
                eq(initiation.payNo()), anyString());
        assertThat(recharges.findByPayNo(initiation.payNo()).orElseThrow().isPaid()).isTrue();
    }

    @Test
    void disablingNewPaymentsStillReconcilesExistingTransactions() {
        var recharge = rechargeService.initiate(BUYER, new BigDecimal("50.00"), OnlinePaymentChannel.ALIPAY);
        var order = cashOrder();
        var initiated = service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.WECHAT);
        when(settings.epay()).thenReturn(new EpaySettings(false, CONFIGURED.gateway(), CONFIGURED.pid(),
                CONFIGURED.merchantPrivateKey(), CONFIGURED.platformPublicKey(), false, false));

        assertThat(service.availableChannels()).isEmpty();
        assertThatThrownBy(() -> rechargeService.initiate(BUYER, BigDecimal.ONE, OnlinePaymentChannel.ALIPAY))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.initiateCash(BUYER, order.id(), OnlinePaymentChannel.WECHAT))
                .isInstanceOf(BusinessException.class);
        var notification = signedNotify(recharge.payNo(), "50.00");
        assertThat(service.handleNotify(notification)).isEqualTo("success");
        assertThat(service.handleNotify(notification)).isEqualTo("success");
        verify(wallet).creditBalance(eq(BUYER), eq(new BigDecimal("50.00")), eq("WALLET_RECHARGE"),
                eq(recharge.payNo()), anyString());

        channel.answerEverything(new EpayClient.EpayOrderQueryResult(true, TRADE_NO, Map.of("money", "39.90")));
        assertThat(service.syncCashPayment(BUYER, order.id()).status()).isEqualTo(OrderStatus.PAID);
        assertThat(attempt(initiated.payNo()).status()).isEqualTo(PaymentAttemptStatus.PAID);
    }

    @Test
    void aNotifyForAnUnknownPayNoFails() {
        String answer = service.handleNotify(signedNotify("R2099-nonexistent", "50.00"));

        // 既不是订单尝试也不是充值单：这条通知不可信
        assertThat(answer).isEqualTo("fail");
    }
}
