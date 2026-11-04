package com.eypasoft.euframe.commerce.aftersale.domain;

import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RefundTest {

    private static final Instant NOW = Instant.parse("2026-10-01T08:00:00Z");

    private static Refund cash() {
        return Refund.ofCash("RF1", 10L, 5L, 7L, new BigDecimal("79.80"), NOW);
    }

    @Test
    void aRefundStartsAsProcessingWithWhatAndHowMuch() {
        Refund points = Refund.ofPoints("RF1", 10L, 5L, 800L, NOW);
        assertThat(points.status()).isEqualTo(RefundStatus.PROCESSING);
        assertThat(points.points()).isEqualTo(800L);
        assertThat(points.amount()).isNull();
        assertThat(points.createdAt()).isEqualTo(NOW);

        Refund unapplied = Refund.ofCash("RF2", 10L, null, 7L, new BigDecimal("79.80"), NOW);
        assertThat(unapplied.afterSaleId()).isNull();
        assertThat(unapplied.paymentAttemptId()).isEqualTo(7L);
    }

    @Test
    void nothingIsRefundedForZero() {
        assertThatThrownBy(() -> Refund.ofPoints("RF1", 10L, 5L, 0L, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Refund.ofBalance("RF1", 10L, 5L, BigDecimal.ZERO, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aChannelAnswerSettlesItOnce() {
        Refund refund = cash();
        refund.succeed(Map.of("code", 0), NOW);

        assertThat(refund.status()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(refund.finishedAt()).isEqualTo(NOW);
        assertThat(refund.channelResponse()).containsEntry("code", 0);
        assertThatThrownBy(() -> refund.fail("迟到的拒绝", null, NOW)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anUnclearAnswerStaysOpenForAPerson() {
        Refund refund = cash();
        refund.markUnknown("通道超时", null);

        assertThat(refund.status()).isEqualTo(RefundStatus.UNKNOWN);
        assertThat(refund.failureReason()).isEqualTo("通道超时");
        assertThat(refund.finishedAt()).isNull();
    }

    @Test
    void aPersonResolvesAnUnclearRefundEitherWayWithEvidence() {
        Refund refunded = cash();
        refunded.markUnknown("通道超时", null);
        assertThatThrownBy(() -> refunded.resolve(true, " ", NOW))
                .isInstanceOf(BusinessException.class).hasMessageContaining("依据");
        assertThatThrownBy(() -> refunded.resolve(true, "长".repeat(Refund.RESOLUTION_NOTE_MAX_LENGTH + 1), NOW))
                .isInstanceOf(BusinessException.class);

        refunded.resolve(true, "通道后台显示已退款", NOW);
        assertThat(refunded.status()).isEqualTo(RefundStatus.SUCCEEDED);
        // 失败原因只说明「为什么没退成」：退成了就不再挂着
        assertThat(refunded.failureReason()).isNull();
        assertThat(refunded.finishedAt()).isEqualTo(NOW);

        Refund notRefunded = cash();
        notRefunded.markUnknown("通道超时", null);
        notRefunded.resolve(false, "通道后台查无此退款", NOW);
        assertThat(notRefunded.status()).isEqualTo(RefundStatus.FAILED);
        assertThat(notRefunded.failureReason()).isEqualTo("通道后台查无此退款");
    }

    @Test
    void aFailedRefundCanOnlyBeMarkedAsRefundedByHand() {
        Refund refund = cash();
        refund.fail("退款 API 未开启", null, NOW);

        // 明确失败：钱没动，记为「没退」毫无意义
        assertThatThrownBy(() -> refund.resolve(false, "确认没退", NOW)).isInstanceOf(BusinessException.class);
        refund.resolve(true, "已在通道后台手工退款", NOW);
        assertThat(refund.status()).isEqualTo(RefundStatus.SUCCEEDED);
    }

    @Test
    void aSettledRefundNeedsNoResolution() {
        Refund refund = cash();
        refund.succeed(null, NOW);

        assertThatThrownBy(() -> refund.resolve(true, "再记一次", NOW))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不需要人工核对");
    }
}
