package com.eypasoft.euframe.commerce.settlement.application;

import com.eypasoft.euframe.commerce.merchant.domain.MerchantTier;
import com.eypasoft.euframe.commerce.settlement.application.port.out.SettlementPersistencePort;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * 定时把到期的订单结算给店铺（规则见 {@link MerchantSettlementService}）。
 *
 * <p>多实例部署靠 {@link ScheduledTaskRunner} 的租约只让一个实例跑；逐单独立事务，一单失败不挡其它单。
 * 即便两个实例同时结算同一张单，也会在锁住订单之后看到对方已经结算而跳过（{@code uk_merchant_settlement_order} 兜底）。</p>
 */
@Component
public class MerchantSettlementJob {

    private static final Logger log = LoggerFactory.getLogger(MerchantSettlementJob.class);

    /** 一轮至多结算这么多张；积压的下一轮接着结，先收货的先结。 */
    static final int BATCH_SIZE = 200;

    private final SettlementPersistencePort settlements;
    private final MerchantSettlementService service;
    private final ScheduledTaskRunner taskRunner;

    MerchantSettlementJob(SettlementPersistencePort settlements, MerchantSettlementService service,
                          ScheduledTaskRunner taskRunner) {
        this.settlements = settlements;
        this.service = service;
        this.taskRunner = taskRunner;
    }

    /** 一小时一轮：期限以天计，晚一个小时结算无妨。 */
    @Scheduled(fixedDelayString = "${app.commerce.settlement-sweep-ms:3600000}")
    public void sweep() {
        taskRunner.tryRun("commerce:merchant-settlement", Duration.ofMinutes(10), this::sweepBatch);
    }

    void sweepBatch() {
        List<Long> orderIds = settlements.findSettleableOrderIds(service.receivedBefore(), BATCH_SIZE);
        if (orderIds.isEmpty()) return;
        Map<String, MerchantTier> tiersByCode = service.loadTiersByCode();
        for (long orderId : orderIds) {
            try {
                service.settle(orderId, tiersByCode);
            } catch (RuntimeException failure) {
                // 一单失败不挡其它单：记日志，下一轮还会再扫到它
                log.warn("merchant settlement failed orderId={}", orderId, failure);
            }
        }
    }
}
