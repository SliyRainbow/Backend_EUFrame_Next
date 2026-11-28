package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.testsupport.PaymentTestKeys;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.order.application.RecordingOrderNotifications;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 订单这一侧对现金通道的两个问题（{@code CashPaymentPort}）：关单前核实、关单时收回支付链接。
 * 落账本身经通知与补单两条路径，由 {@link PaymentServiceTest} 覆盖。
 */
class CashPaymentSettlementTest {

    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");

    private InMemoryOrders orders;
    private InMemoryPaymentAttempts attempts;
    private FakeEpayClient channel;
    private CashPaymentSettlement settlement;
    private ShopOrder order;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        orders = new InMemoryOrders(clock);
        attempts = new InMemoryPaymentAttempts();
        channel = new FakeEpayClient();
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.epay()).thenReturn(new EpaySettings(true, "https://pay.example.com", "1001",
                PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, true));
        settlement = new CashPaymentSettlement(orders, attempts, channel, settings,
                new RecordingOrderNotifications().notifier(new MerchantStorageStub(11L, 31L)),
                TransactionOperations.withoutTransaction(), clock);
        order = orders.save(OrderTestFixtures.pendingOrder("202609200001", 21L, 11L,
                List.of(OrderLine.of(100L, 1L, "亚克力立牌", "标准款", new BigDecimal("39.90"), null, 1)),
                "key-1", NOW));
    }

    /** 这张单开过的一个支付链接。 */
    private PaymentAttempt link(String suffix) {
        return attempts.save(PaymentAttempt.create(order.orderNo() + "-" + suffix, order.id(),
                new BigDecimal("39.90")));
    }

    private PaymentAttemptStatus statusOf(PaymentAttempt attempt) {
        return attempts.findByPayNo(attempt.payNo()).orElseThrow().status();
    }

    // ------------------------------------------------------------------
    // 关单前核实
    // ------------------------------------------------------------------

    @Test
    void anOrderThatNeverStartedACashPaymentIsUnpaidWithoutAskingTheChannel() {
        assertThat(settlement.confirmUnpaid(order.id())).isTrue();
        assertThat(channel.queries()).isZero();
    }

    @Test
    void everyOpenLinkIsCheckedBeforeTheOrderMayBeClosed() {
        PaymentAttempt first = link("0000000a");
        PaymentAttempt second = link("0000000b");

        assertThat(settlement.confirmUnpaid(order.id())).isTrue();
        assertThat(channel.queried()).containsExactlyInAnyOrder(first.payNo(), second.payNo());
    }

    @Test
    void aPaidLinkSettlesTheOrderInsteadOfLettingItClose() {
        PaymentAttempt older = link("0000000a");
        PaymentAttempt paid = link("0000000b");
        channel.paid(paid.payNo(), "39.90");

        assertThat(settlement.confirmUnpaid(order.id())).isFalse();
        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
        assertThat(statusOf(paid)).isEqualTo(PaymentAttemptStatus.PAID);
        // 结清之后别的链接不能再结清它
        assertThat(statusOf(older)).isEqualTo(PaymentAttemptStatus.CLOSED);
    }

    @Test
    void anUnreachableChannelIsNotTakenAsUnpaid() {
        link("0000000a");
        channel.goesDown();

        assertThatThrownBy(() -> settlement.confirmUnpaid(order.id()))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(502));
    }

    @Test
    void aWrongAmountFromTheChannelIsNeitherSettledNorTakenAsUnpaid() {
        PaymentAttempt attempt = link("0000000a");
        channel.paid(attempt.payNo(), "0.01");

        assertThatThrownBy(() -> settlement.confirmUnpaid(order.id()))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(502));
        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(statusOf(attempt)).isEqualTo(PaymentAttemptStatus.CREATED);
    }

    // ------------------------------------------------------------------
    // 关单时收回支付链接
    // ------------------------------------------------------------------

    @Test
    void closingAnOrdersPaymentsClosesEveryOpenLinkButKeepsMoneyAlreadyReceived() {
        PaymentAttempt first = link("0000000a");
        PaymentAttempt second = link("0000000b");
        PaymentAttempt refundDue = link("0000000c");
        refundDue.recordUnapplied("T-OLD", null, NOW);
        attempts.save(refundDue);

        settlement.closeOpenPayments(order.id());

        assertThat(statusOf(first)).isEqualTo(PaymentAttemptStatus.CLOSED);
        assertThat(statusOf(second)).isEqualTo(PaymentAttemptStatus.CLOSED);
        // 收过钱的不动：那是要退回去的钱
        assertThat(statusOf(refundDue)).isEqualTo(PaymentAttemptStatus.UNAPPLIED);
    }
}
