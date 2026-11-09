package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.domain.Refund;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient.RefundOutcome;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class RefundSweepJobTest {

    private static final ScheduledTaskRunner RUN_NOW = (name, lease, task) -> {
        task.run();
        return true;
    };

    private final AfterSaleTestBed bed = new AfterSaleTestBed();
    private final RefundSweepJob job = new RefundSweepJob(bed.refunds, bed.attempts, bed.executor, bed.settings,
            RUN_NOW, bed.clock);

    /** 订单已用余额付清之后，买家又在旧支付页付了一笔。 */
    private PaymentAttempt unappliedPayment() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        PaymentAttempt late = PaymentAttempt.create(order.orderNo() + "-late0001", order.id(), order.totalAmount());
        late.recordUnapplied("T-LATE", null, bed.clock.instant());
        return bed.attempts.save(late);
    }

    /** 记下了「处理中」、却没等到通道答复（进程在调通道的途中没了）。 */
    private Refund stalledRefund() {
        ShopOrder order = bed.paidOrder(PaymentMethod.CASH);
        PaymentAttempt receipt = bed.attempts.findByOrder(order.id()).getFirst();
        return bed.refunds.save(Refund.ofCash("RF-STALLED", order.id(), null, receipt.id(),
                new BigDecimal("79.80"), bed.clock.instant()));
    }

    @Test
    void anUnappliedPaymentFromAnotherChannelIsNotRefundedThroughEpay() {
        PaymentAttempt late = unappliedPayment();
        bed.attempts.save(PaymentAttempt.rehydrate(late.id(), late.payNo(), late.orderId(), "ALIPAY",
                late.amount(), late.status(), late.channelTradeNo(), late.rawNotify(), late.notifyCount(), late.paidAt()));

        job.sweep();

        assertThat(bed.epay.refundRequests()).isEmpty();
        assertThat(bed.refunds.all()).isEmpty();
        assertThat(bed.attempts.findByPayNo(late.payNo()).orElseThrow().status()).isEqualTo(PaymentAttemptStatus.UNAPPLIED);
    }

    @Test
    void unappliedCashIsReturnedWithoutAnyoneAsking() {
        PaymentAttempt late = unappliedPayment();

        job.sweep();

        assertThat(bed.attempts.findByPayNo(late.payNo()).orElseThrow().status())
                .isEqualTo(PaymentAttemptStatus.RETURNED);
        assertThat(bed.epay.refundRequests()).hasSize(1);

        job.sweep();
        assertThat(bed.epay.refundRequests()).hasSize(1);
    }

    @Test
    void aReturnThatFailedOnceIsLeftToAPerson() {
        PaymentAttempt late = unappliedPayment();
        bed.epay.answerRefunds(RefundOutcome.REJECTED, "商户未开启退款API");
        job.sweep();
        bed.epay.answerRefunds(RefundOutcome.SUCCEEDED, "退款成功");

        // 失败多半是通道设置问题：自动重试只会一遍遍撞墙，交给人核对后手动重退
        job.sweep();

        assertThat(bed.epay.refundRequests()).hasSize(1);
        assertThat(bed.attempts.findByPayNo(late.payNo()).orElseThrow().status())
                .isEqualTo(PaymentAttemptStatus.UNAPPLIED);
    }

    @Test
    void withoutAChannelNothingIsAttemptedAndNothingIsSpoiled() {
        PaymentAttempt late = unappliedPayment();
        bed.channelConfigured(false);

        job.sweep();

        assertThat(bed.refunds.all()).isEmpty();
        // 通道配好之后照样自动退：没有留下一笔「失败」挡住它
        bed.channelConfigured(true);
        job.sweep();
        assertThat(bed.attempts.findByPayNo(late.payNo()).orElseThrow().status())
                .isEqualTo(PaymentAttemptStatus.RETURNED);
    }

    @Test
    void aRefundStuckInProcessingIsHandedToAPersonNotRetried() {
        Refund stalled = stalledRefund();
        bed.clock.advance(RefundExecutor.STALE_AFTER.plus(Duration.ofSeconds(1)));

        job.sweep();

        Refund handedOver = bed.refunds.findById(stalled.id()).orElseThrow();
        assertThat(handedOver.status()).isEqualTo(RefundStatus.UNKNOWN);
        assertThat(handedOver.failureReason()).contains("不知道通道是否收到了退款请求");
        assertThat(bed.epay.refundRequests()).isEmpty();
    }

    @Test
    void aFreshRefundIsLeftToFinish() {
        Refund processing = stalledRefund();
        bed.clock.advance(RefundExecutor.STALE_AFTER.minus(Duration.ofSeconds(1)));

        job.sweep();

        assertThat(bed.refunds.findById(processing.id()).orElseThrow().status()).isEqualTo(RefundStatus.PROCESSING);
    }
}
