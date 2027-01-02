package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort.PendingOrderCandidate;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * 待支付订单的超时回收。
 *
 * <p>买家下单不付会占着库存：30 分钟未付的订单由这里取消并回补库存。
 * 多实例部署靠 {@link ScheduledTaskRunner} 的租约只让一个实例跑；
 * 逐单独立事务（{@link OrderLifecycleService#cancelOverdue}），一单失败不挡其它单。</p>
 *
 * <p>发起过现金支付的订单，关单前先向通道查一次：通道查不到时先不关，下一轮再试；
 * 连续查不到超过 {@link #CHANNEL_UNREACHABLE_GRACE} 才照样关——库存不能被一个故障的通道无限期占着，
 * 之后真到账的钱会被记成待退款，不会丢。</p>
 */
@Component
public class OrderTimeoutCancellationJob {

    private static final Logger log = LoggerFactory.getLogger(OrderTimeoutCancellationJob.class);

    /** 待支付订单的存活窗口。与前端结算页的倒计时一致。 */
    static final Duration PENDING_TTL = Duration.ofMinutes(30);

    /** 通道一直查不到时，过了存活窗口还要再等多久才照样关单。 */
    static final Duration CHANNEL_UNREACHABLE_GRACE = Duration.ofMinutes(30);

    /** 每轮至多处理多少张：挡住积压时一轮把全表读进内存。 */
    static final int BATCH_SIZE = 100;

    /**
     * 每轮最多花多久。租约是 4 分钟，查一次单最长 10 秒；留出余量，没处理完的下一轮接着做，
     * 而不是跑过租约、让另一个实例同时开始扫同一批单。
     */
    static final Duration SWEEP_BUDGET = Duration.ofMinutes(3);

    private final OrderPersistencePort orders;
    private final OrderLifecycleService lifecycle;
    private final ScheduledTaskRunner taskRunner;
    private final Clock clock;

    @Autowired
    public OrderTimeoutCancellationJob(OrderPersistencePort orders, OrderLifecycleService lifecycle,
                                       ScheduledTaskRunner taskRunner) {
        this(orders, lifecycle, taskRunner, Clock.systemUTC());
    }

    OrderTimeoutCancellationJob(OrderPersistencePort orders, OrderLifecycleService lifecycle,
                                ScheduledTaskRunner taskRunner, Clock clock) {
        this.orders = orders;
        this.lifecycle = lifecycle;
        this.taskRunner = taskRunner;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.commerce.order-timeout-sweep-ms:300000}")
    public void sweep() {
        taskRunner.tryRun("commerce:order-timeout-cancel", Duration.ofMinutes(4), this::sweepBatch);
    }

    void sweepBatch() {
        Instant startedAt = clock.instant();
        Instant deadline = startedAt.plus(SWEEP_BUDGET);
        Instant overdue = startedAt.minus(PENDING_TTL);
        Instant givenUpOnChannel = overdue.minus(CHANNEL_UNREACHABLE_GRACE);
        List<PendingOrderCandidate> batch = orders.findPendingCandidatesBefore(overdue, BATCH_SIZE);
        for (PendingOrderCandidate candidate : batch) {
            if (clock.instant().isAfter(deadline)) {
                log.info("order timeout sweep stopped at budget, remaining orders go to the next round");
                return;
            }
            try {
                lifecycle.cancelOverdue(candidate.id(), candidate.createdAt().isBefore(givenUpOnChannel));
            } catch (RuntimeException failure) {
                // 一单失败不挡其它单：记日志，下一轮还会再扫到它
                log.warn("order timeout cancel failed for order {}", candidate.id(), failure);
            }
        }
    }
}
