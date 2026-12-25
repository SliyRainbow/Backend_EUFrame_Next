package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.RefundPersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.Refund;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptPersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * 退款的两件善后：
 * <ol>
 *   <li>处理中太久没有结论的（调通道的途中进程没了）交人工核对——不知道通道收没收到请求，绝不再退一次；</li>
 *   <li>收到了却没能入账的现金（订单已取消或已用别的方式付清时到账的钱）自动原路退回。
 *       只退从没发起过退款的：发起过的哪怕失败了也交人工，失败多半是通道设置问题，自动重试只会一遍遍撞同一堵墙。</li>
 * </ol>
 *
 * <p>多实例部署靠 {@link ScheduledTaskRunner} 的租约只让一个实例跑；即便两个实例同时退同一笔，
 * 也会在锁住订单之后看到对方的那笔退款而停下（{@code uk_refund_attempt_live} 是兜底）。</p>
 */
@Component
public class RefundSweepJob {

    private static final Logger log = LoggerFactory.getLogger(RefundSweepJob.class);

    static final int BATCH_SIZE = 50;
    static final Duration SWEEP_BUDGET = Duration.ofMinutes(3);

    private final RefundPersistencePort refunds;
    private final PaymentAttemptPersistencePort attempts;
    private final RefundExecutor executor;
    private final RuntimeSettingsProvider runtimeSettings;
    private final ScheduledTaskRunner taskRunner;
    private final Clock clock;

    @Autowired
    RefundSweepJob(RefundPersistencePort refunds, PaymentAttemptPersistencePort attempts, RefundExecutor executor,
                   RuntimeSettingsProvider runtimeSettings, ScheduledTaskRunner taskRunner) {
        this(refunds, attempts, executor, runtimeSettings, taskRunner, Clock.systemUTC());
    }

    RefundSweepJob(RefundPersistencePort refunds, PaymentAttemptPersistencePort attempts, RefundExecutor executor,
                   RuntimeSettingsProvider runtimeSettings, ScheduledTaskRunner taskRunner, Clock clock) {
        this.refunds = refunds;
        this.attempts = attempts;
        this.executor = executor;
        this.runtimeSettings = runtimeSettings;
        this.taskRunner = taskRunner;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.commerce.refund-sweep-ms:300000}")
    public void sweep() {
        taskRunner.tryRun("commerce:refund-sweep", Duration.ofMinutes(4), this::sweepBatch);
    }

    void sweepBatch() {
        java.time.Instant deadline = clock.instant().plus(SWEEP_BUDGET);
        for (Refund stalled : refunds.findProcessingBefore(clock.instant().minus(RefundExecutor.STALE_AFTER),
                BATCH_SIZE)) {
            if (!clock.instant().isBefore(deadline)) {
                return;
            }
            try {
                executor.markStale(stalled);
            } catch (RuntimeException failure) {
                log.warn("refund stall handover failed refundNo={}", stalled.refundNo(), failure);
            }
        }
        // 通道没配置时不发起：发起了也只会记一笔失败，这笔钱就再也轮不到自动退回了
        if (!runtimeSettings.epay().configured()) return;
        List<Long> unreturned = refunds.findUnappliedPaymentsNeverRefunded(BATCH_SIZE);
        for (PaymentAttempt receipt : attempts.findAllByIds(unreturned)) {
            if (!clock.instant().isBefore(deadline)) {
                return;
            }
            try {
                executor.returnUnapplied(receipt.payNo(), OrderActor.SYSTEM, null);
            } catch (RuntimeException failure) {
                log.warn("unapplied payment return failed payNo={}", receipt.payNo(), failure);
            }
        }
    }
}
