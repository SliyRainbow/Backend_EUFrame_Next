package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.testsupport.PaymentTestKeys;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.order.application.RecordingOrderNotifications;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptPersistencePort;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentGroupPersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroup;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroupOrder;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroupStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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
    private RecordingPaymentAttempts attempts;
    private RecordingPaymentGroups paymentGroups;
    private FakeEpayClient channel;
    private CashPaymentSettlement settlement;
    private ShopOrder order;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        orders = new InMemoryOrders(clock);
        attempts = new RecordingPaymentAttempts(new InMemoryPaymentAttempts());
        paymentGroups = new RecordingPaymentGroups(new InMemoryPaymentGroups());
        channel = new FakeEpayClient();
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.epay()).thenReturn(new EpaySettings(true, "https://pay.example.com", "1001",
                PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, true));
        settlement = new CashPaymentSettlement(orders, attempts, paymentGroups, channel, settings,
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

    private PaymentGroup group(String outTradeNo, long orderId) {
        return paymentGroups.save(PaymentGroup.create(outTradeNo, 21L,
                List.of(new PaymentGroupOrder(orderId, new BigDecimal("39.90"))), NOW));
    }

    private PaymentAttemptStatus statusOf(PaymentAttempt attempt) {
        return attempts.findByPayNo(attempt.payNo()).orElseThrow().status();
    }

    private PaymentGroup reloadGroup(PaymentGroup group) {
        return paymentGroups.findById(group.id()).orElseThrow();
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

    @Test
    void closingAnOrdersPaymentsDelegatesToBulkCloseMethodsWithoutPerRowLoops() {
        ShopOrder otherOrder = orders.save(OrderTestFixtures.pendingOrder("202609200002", 21L, 11L,
                List.of(OrderLine.of(100L, 1L, "亚克力立牌", "标准款", new BigDecimal("39.90"), null, 1)),
                "key-2", NOW));
        PaymentAttempt first = link("0000000a");
        PaymentAttempt second = link("0000000b");
        PaymentAttempt refundDue = link("0000000c");
        refundDue.recordUnapplied("T-OLD", null, NOW);
        attempts.save(refundDue);
        PaymentGroup firstGroup = group("GRP-20260920-01", order.id());
        PaymentGroup secondGroup = group("GRP-20260920-02", order.id());
        PaymentGroup paidGroup = group("GRP-20260920-03", order.id());
        paidGroup.settle("T-GRP-PAID", null, NOW);
        paymentGroups.save(paidGroup);
        PaymentGroup otherGroup = group("GRP-20260920-04", otherOrder.id());

        attempts.resetCounts();
        paymentGroups.resetCounts();

        settlement.closeOpenPayments(order.id());

        assertThat(statusOf(first)).isEqualTo(PaymentAttemptStatus.CLOSED);
        assertThat(statusOf(second)).isEqualTo(PaymentAttemptStatus.CLOSED);
        assertThat(statusOf(refundDue)).isEqualTo(PaymentAttemptStatus.UNAPPLIED);
        assertThat(reloadGroup(firstGroup).status()).isEqualTo(PaymentGroupStatus.CANCELLED);
        assertThat(reloadGroup(firstGroup).cancelledAt()).isEqualTo(NOW);
        assertThat(reloadGroup(secondGroup).status()).isEqualTo(PaymentGroupStatus.CANCELLED);
        assertThat(reloadGroup(secondGroup).cancelledAt()).isEqualTo(NOW);
        assertThat(reloadGroup(paidGroup).status()).isEqualTo(PaymentGroupStatus.PAID);
        assertThat(reloadGroup(otherGroup).status()).isEqualTo(PaymentGroupStatus.CREATED);

        assertThat(attempts.closeOpenByOrderIdsCalls).containsExactly(List.of(order.id()));
        assertThat(attempts.findOpenByOrderCalls).isZero();
        assertThat(attempts.saveCalls).isZero();
        assertThat(paymentGroups.cancelOpenByOrderIdsCalls)
                .containsExactly(new CancelGroupCall(List.of(order.id()), null, NOW));
        assertThat(paymentGroups.findOpenByOrderCalls).isZero();
        assertThat(paymentGroups.saveCalls).isZero();
    }

    @Test
    void singleOrderSettlementDelegatesToBulkCloseMethodsWithoutPerRowLoops() {
        PaymentAttempt older = link("0000000a");
        PaymentAttempt paid = link("0000000b");
        PaymentGroup openGroup = group("GRP-20260920-10", order.id());

        attempts.resetCounts();
        paymentGroups.resetCounts();

        settlement.recordReceived(paid, "T-100", Map.of("money", "39.90"));

        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
        assertThat(statusOf(paid)).isEqualTo(PaymentAttemptStatus.PAID);
        assertThat(statusOf(older)).isEqualTo(PaymentAttemptStatus.CLOSED);
        assertThat(reloadGroup(openGroup).status()).isEqualTo(PaymentGroupStatus.CANCELLED);
        assertThat(reloadGroup(openGroup).cancelledAt()).isEqualTo(NOW);

        assertThat(attempts.closeOpenByOrderIdsCalls).containsExactly(List.of(order.id()));
        assertThat(attempts.findOpenByOrderCalls).isZero();
        assertThat(attempts.saveCalls).isEqualTo(1);
        assertThat(paymentGroups.cancelOpenByOrderIdsCalls)
                .containsExactly(new CancelGroupCall(List.of(order.id()), null, NOW));
        assertThat(paymentGroups.findOpenByOrderCalls).isZero();
        assertThat(paymentGroups.saveCalls).isZero();
    }

    @Test
    void closingAnOrderWithNoOpenAttemptsOrGroupsInvokesBulkMethodsSafely() {
        attempts.resetCounts();
        paymentGroups.resetCounts();

        settlement.closeOpenPayments(order.id());

        assertThat(attempts.closeOpenByOrderIdsCalls).containsExactly(List.of(order.id()));
        assertThat(attempts.findOpenByOrderCalls).isZero();
        assertThat(attempts.saveCalls).isZero();
        assertThat(paymentGroups.cancelOpenByOrderIdsCalls)
                .containsExactly(new CancelGroupCall(List.of(order.id()), null, NOW));
        assertThat(paymentGroups.findOpenByOrderCalls).isZero();
        assertThat(paymentGroups.saveCalls).isZero();
    }

    private record CancelGroupCall(List<Long> orderIds, Long excludeGroupId, Instant cancelledAt) {
    }

    private static final class RecordingPaymentAttempts implements PaymentAttemptPersistencePort {

        private final InMemoryPaymentAttempts delegate;
        private int findOpenByOrderCalls;
        private int saveCalls;
        private final List<List<Long>> closeOpenByOrderIdsCalls = new ArrayList<>();

        private RecordingPaymentAttempts(InMemoryPaymentAttempts delegate) {
            this.delegate = delegate;
        }

        private void resetCounts() {
            findOpenByOrderCalls = 0;
            saveCalls = 0;
            closeOpenByOrderIdsCalls.clear();
        }

        @Override
        public PaymentAttempt save(PaymentAttempt attempt) {
            saveCalls++;
            return delegate.save(attempt);
        }

        @Override
        public boolean recordAdditionalReceipt(long attemptId, String tradeNo) {
            return delegate.recordAdditionalReceipt(attemptId, tradeNo);
        }

        @Override
        public Optional<PaymentAttempt> findByPayNo(String payNo) {
            return delegate.findByPayNo(payNo);
        }

        @Override
        public List<PaymentAttempt> findAllByIds(Collection<Long> attemptIds) {
            return delegate.findAllByIds(attemptIds);
        }

        @Override
        public List<PaymentAttempt> findOpenByOrder(long orderId) {
            findOpenByOrderCalls++;
            return delegate.findOpenByOrder(orderId);
        }

        @Override
        public List<PaymentAttempt> findOpenByOrderIds(Collection<Long> orderIds) {
            return delegate.findOpenByOrderIds(orderIds);
        }

        @Override
        public void closeOpenByOrderIds(Collection<Long> orderIds) {
            closeOpenByOrderIdsCalls.add(List.copyOf(orderIds));
            delegate.closeOpenByOrderIds(orderIds);
        }

        @Override
        public List<PaymentAttempt> findUnpaidByOrder(long orderId, int limit) {
            return delegate.findUnpaidByOrder(orderId, limit);
        }

        @Override
        public List<PaymentAttempt> findByOrder(long orderId) {
            return delegate.findByOrder(orderId);
        }

        @Override
        public PageResult<PaymentAttempt> findByStatus(PaymentAttemptStatus status, PageWindow window) {
            return delegate.findByStatus(status, window);
        }
    }

    private static final class RecordingPaymentGroups implements PaymentGroupPersistencePort {

        private final InMemoryPaymentGroups delegate;
        private int findOpenByOrderCalls;
        private int saveCalls;
        private final List<CancelGroupCall> cancelOpenByOrderIdsCalls = new ArrayList<>();

        private RecordingPaymentGroups(InMemoryPaymentGroups delegate) {
            this.delegate = delegate;
        }

        private void resetCounts() {
            findOpenByOrderCalls = 0;
            saveCalls = 0;
            cancelOpenByOrderIdsCalls.clear();
        }

        @Override
        public PaymentGroup save(PaymentGroup group) {
            saveCalls++;
            return delegate.save(group);
        }

        @Override
        public Optional<PaymentGroup> findById(long groupId) {
            return delegate.findById(groupId);
        }

        @Override
        public Optional<PaymentGroup> findByOutTradeNo(String outTradeNo) {
            return delegate.findByOutTradeNo(outTradeNo);
        }

        @Override
        public List<PaymentGroup> findOpenByOrder(long orderId) {
            findOpenByOrderCalls++;
            return delegate.findOpenByOrder(orderId);
        }

        @Override
        public List<PaymentGroup> findOpenByOrderIds(Collection<Long> orderIds) {
            return delegate.findOpenByOrderIds(orderIds);
        }

        @Override
        public void cancelOpenByOrderIds(Collection<Long> orderIds, Long excludeGroupId, Instant cancelledAt) {
            cancelOpenByOrderIdsCalls.add(new CancelGroupCall(List.copyOf(orderIds), excludeGroupId, cancelledAt));
            delegate.cancelOpenByOrderIds(orderIds, excludeGroupId, cancelledAt);
        }

        @Override
        public void cancelByIds(Collection<Long> groupIds, Instant cancelledAt) {
            delegate.cancelByIds(groupIds, cancelledAt);
        }

        @Override
        public List<PaymentGroup> findUnpaidByOrder(long orderId, int limit) {
            return delegate.findUnpaidByOrder(orderId, limit);
        }
    }
}
