package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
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
 * 已发货订单的超时自动确认。
 *
 * <p>买家收到货后往往不会回来点「确认收货」，订单就永远停在已发货——
 * 商户的待办列表清不空、结算也无从起算。发货满 15 天仍未确认的由这里代为确认。</p>
 *
 * <p>多实例部署靠 {@link ScheduledTaskRunner} 的租约只让一个实例跑；
 * 逐单独立事务（{@link OrderShippingService#confirmReceiptBySystem}），一单失败不挡其它单。
 * 与超时取消任务同构。</p>
 */
@Component
public class OrderAutoConfirmReceiptJob {

    private static final Logger log = LoggerFactory.getLogger(OrderAutoConfirmReceiptJob.class);

    /**
     * 发货后到自动确认的窗口。
     *
     * <p>取 15 天：主流电商是 7~15 天，取上限给买家留足签收与检查的时间；
     * 将来若要让平台可配，这里换成读 mall_policy，而不是散到调用处。</p>
     */
    static final Duration CONFIRM_WINDOW = Duration.ofDays(15);
    static final int BATCH_SIZE = 100;

    private final OrderPersistencePort orders;
    private final OrderShippingService shipping;
    private final ScheduledTaskRunner taskRunner;
    private final Clock clock;

    @Autowired
    public OrderAutoConfirmReceiptJob(OrderPersistencePort orders, OrderShippingService shipping,
                                      ScheduledTaskRunner taskRunner) {
        this(orders, shipping, taskRunner, Clock.systemUTC());
    }

    OrderAutoConfirmReceiptJob(OrderPersistencePort orders, OrderShippingService shipping,
                               ScheduledTaskRunner taskRunner, Clock clock) {
        this.orders = orders;
        this.shipping = shipping;
        this.taskRunner = taskRunner;
        this.clock = clock;
    }

    /** 一小时一轮足够：窗口以天计，扫得再勤也只是重复查同一批。 */
    @Scheduled(fixedDelayString = "${app.commerce.order-auto-confirm-sweep-ms:3600000}")
    public void sweep() {
        taskRunner.tryRun("commerce:order-auto-confirm", Duration.ofMinutes(4), this::sweepBatch);
    }

    void sweepBatch() {
        List<ShopOrder> overdue = orders.findShippedBefore(clock.instant().minus(CONFIRM_WINDOW), BATCH_SIZE);
        for (ShopOrder order : overdue) {
            try {
                shipping.confirmReceiptBySystem(order.id());
            } catch (RuntimeException failure) {
                // 一单失败不挡其它单：记日志，下一轮还会再扫到它
                log.warn("order auto confirm failed for order {}", order.id(), failure);
            }
        }
    }
}
