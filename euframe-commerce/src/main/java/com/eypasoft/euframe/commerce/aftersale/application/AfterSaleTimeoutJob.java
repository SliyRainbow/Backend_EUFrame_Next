package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/**
 * 售后的到期推进：店主逾期未答复视为同意、被拒后逾期没申请介入就关闭、逾期没寄回就关闭、
 * 店主逾期没确认收到退货视为收到（规则在 {@link AfterSale#expire}）。没有哪一步会因为某一方不理睬而永远悬着。
 *
 * <p>多实例部署靠 {@link ScheduledTaskRunner} 的租约只让一个实例跑；逐单独立事务，一单失败不挡其它单。
 * 推进到退款的当场发起退款，现金退款在那一单的事务提交之后调通道。</p>
 */
@Component
public class AfterSaleTimeoutJob {

    private static final Logger log = LoggerFactory.getLogger(AfterSaleTimeoutJob.class);

    /** 一轮至多推进这么多张；积压的下一轮接着推，先到期的先推。 */
    static final int BATCH_SIZE = 100;
    /** 单轮扫描挂钟时间上限，严格小于分布式任务租约（4 分钟），防止外部支付通道慢响应导致租约过期重叠。 */
    static final Duration SWEEP_BUDGET = Duration.ofMinutes(3);

    private final AfterSalePersistencePort afterSales;
    private final AfterSaleWorkflow workflow;
    private final ScheduledTaskRunner taskRunner;
    private final Clock clock;

    @Autowired
    AfterSaleTimeoutJob(AfterSalePersistencePort afterSales, AfterSaleWorkflow workflow,
                        ScheduledTaskRunner taskRunner) {
        this(afterSales, workflow, taskRunner, Clock.systemUTC());
    }

    AfterSaleTimeoutJob(AfterSalePersistencePort afterSales, AfterSaleWorkflow workflow, ScheduledTaskRunner taskRunner,
                        Clock clock) {
        this.afterSales = afterSales;
        this.workflow = workflow;
        this.taskRunner = taskRunner;
        this.clock = clock;
    }

    /** 五分钟一轮：期限以小时、天计，晚几分钟推进无妨。 */
    @Scheduled(fixedDelayString = "${app.commerce.after-sale-sweep-ms:300000}")
    public void sweep() {
        taskRunner.tryRun("commerce:after-sale-timeout", Duration.ofMinutes(4), this::sweepBatch);
    }

    void sweepBatch() {
        java.time.Instant deadline = clock.instant().plus(SWEEP_BUDGET);
        for (AfterSale overdue : afterSales.findOverdue(clock.instant(), BATCH_SIZE)) {
            if (!clock.instant().isBefore(deadline)) {
                break;
            }
            try {
                workflow.expire(overdue);
            } catch (RuntimeException failure) {
                // 一单失败不挡其它单：记日志，下一轮还会再扫到它
                log.warn("after-sale timeout advance failed afterSaleId={}", overdue.id(), failure);
            }
        }
    }
}
