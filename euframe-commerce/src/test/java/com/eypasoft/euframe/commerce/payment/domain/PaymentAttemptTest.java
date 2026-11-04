package com.eypasoft.euframe.commerce.payment.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentAttemptTest {

    private static final Instant NOW = Instant.parse("2026-10-01T08:00:00Z");

    private static PaymentAttempt unapplied() {
        PaymentAttempt attempt = PaymentAttempt.rehydrate(1L, "202610010001-a1b2c3d4", 10L, "EPAY",
                new BigDecimal("79.80"), PaymentAttemptStatus.CREATED, null, null, 0, null);
        attempt.recordUnapplied("T-1", null, NOW);
        return attempt;
    }

    @Test
    void moneyThatCouldNotBeAppliedIsReturned() {
        PaymentAttempt attempt = unapplied();

        attempt.markReturned();
        attempt.markReturned();

        assertThat(attempt.status()).isEqualTo(PaymentAttemptStatus.RETURNED);
        // 退回了仍是收过钱的尝试：流水号与到账时间留着对账，通道重发的通知据此直接确认
        assertThat(attempt.hasReceivedMoney()).isTrue();
        assertThat(attempt.hasRecordedTrade("T-1")).isTrue();
        assertThat(attempt.paidAt()).isEqualTo(NOW);
    }

    @Test
    void onlyUnappliedMoneyCanBeReturned() {
        PaymentAttempt settled = PaymentAttempt.rehydrate(1L, "202610010001-a1b2c3d4", 10L, "EPAY",
                new BigDecimal("79.80"), PaymentAttemptStatus.CREATED, null, null, 0, null);
        settled.settle("T-1", null, NOW);

        // 结清了订单的钱走售后退款，不在这里
        assertThatThrownBy(settled::markReturned).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void returnedMoneyNeverSettlesAnOrderOrTurnsUnappliedAgain() {
        PaymentAttempt attempt = unapplied();
        attempt.markReturned();

        assertThatThrownBy(() -> attempt.settle("T-1", null, NOW)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> attempt.recordUnapplied("T-2", null, NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(attempt::close).isInstanceOf(IllegalStateException.class);
    }
}
