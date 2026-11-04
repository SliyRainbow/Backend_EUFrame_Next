package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.commerce.application.port.in.OverseeCashPaymentsUseCase.CashPaymentView;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.common.model.PageWindow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class CashPaymentOversightServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-03T08:00:00Z");

    private final InMemoryPaymentAttempts attempts = new InMemoryPaymentAttempts();
    private final InMemoryOrders orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));
    private final CashPaymentOversightService service = new CashPaymentOversightService(attempts, orders);

    private long order(String orderNo) {
        return orders.save(OrderTestFixtures.pendingOrder(orderNo, 21L, 11L,
                List.of(OrderLine.of(100L, 7L, "亚克力立牌", "标准款", new BigDecimal("39.90"), 400L, 1)),
                "key-" + orderNo, NOW)).id();
    }

    private PaymentAttempt link(long orderId, String payNo) {
        return attempts.save(PaymentAttempt.create(payNo, orderId, new BigDecimal("39.90")));
    }

    @Test
    void anOrdersLinksAreListedNewestFirstWithWhatTheyReceived() {
        long orderId = order("202610030001");
        PaymentAttempt first = link(orderId, "202610030001-0000000a");
        first.settle("T-1", null, NOW);
        attempts.save(first);
        PaymentAttempt second = link(orderId, "202610030001-0000000b");
        link(order("202610030002"), "202610030002-0000000c");

        assertThat(service.paymentsOf(orderId)).satisfiesExactly(
                latest -> {
                    assertThat(latest.payNo()).isEqualTo(second.payNo());
                    assertThat(latest.orderNo()).isEqualTo("202610030001");
                    assertThat(latest.status()).isEqualTo("CREATED");
                    assertThat(latest.channelTradeNo()).isNull();
                },
                settled -> {
                    assertThat(settled.status()).isEqualTo("PAID");
                    assertThat(settled.channelTradeNo()).isEqualTo("T-1");
                    assertThat(settled.paidAt()).isEqualTo(NOW);
                });
    }

    @Test
    void refundsDueListOnlyMoneyThatMustGoBackOldestFirstWithTheirOrderNumbers() {
        long paidOrder = order("202610030001");
        PaymentAttempt settled = link(paidOrder, "202610030001-0000000a");
        settled.settle("T-1", null, NOW);
        attempts.save(settled);
        PaymentAttempt late = link(paidOrder, "202610030001-0000000b");
        late.recordUnapplied("T-2", null, NOW);
        attempts.save(late);
        PaymentAttempt afterCancel = link(order("202610030002"), "202610030002-0000000c");
        afterCancel.close();
        afterCancel.recordUnapplied("T-3", null, NOW);
        attempts.save(afterCancel);
        link(order("202610030003"), "202610030003-0000000d");

        assertThat(service.refundsDue(new PageWindow(0, 20)).content())
                .extracting(CashPaymentView::channelTradeNo, CashPaymentView::orderNo)
                .containsExactly(tuple("T-2", "202610030001"),
                        tuple("T-3", "202610030002"));
    }
}
