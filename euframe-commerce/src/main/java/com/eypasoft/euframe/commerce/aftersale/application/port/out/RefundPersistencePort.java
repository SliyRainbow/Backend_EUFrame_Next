package com.eypasoft.euframe.commerce.aftersale.application.port.out;

import com.eypasoft.euframe.commerce.aftersale.domain.Refund;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 退款执行记录的持久化出站端口。 */
public interface RefundPersistencePort {

    /**
     * 新建或更新。新建撞 {@code uk_refund_attempt_live} / {@code uk_refund_order_wallet_live}
     * 说明这笔钱已经有一笔没失败的退款——并发的第二次退款在这里被拦下。
     */
    Refund save(Refund refund);

    Optional<Refund> findById(long refundId);

    /** 这张单的退款，新的在前。 */
    List<Refund> findByOrder(long orderId);

    /** 这张售后单的退款，新的在前。 */
    List<Refund> findByAfterSale(long afterSaleId);

    /** 这笔现金收款上没失败的退款（至多一笔）。 */
    Optional<Refund> findLiveByPaymentAttempt(long paymentAttemptId);

    /** 按状态（待人工处理的 FAILED、UNKNOWN），先到的在前。 */
    PageResult<Refund> findByStatus(RefundStatus status, PageWindow window);

    /** 按状态统计退款记录数量。 */
    long countByStatus(RefundStatus status);

    /**
     * 没能入账、也从没发起过退款的现金收款（支付尝试 id），先到的在前，至多 {@code limit} 笔。
     *
     * <p>系统只自动退这些。发起过的——哪怕失败了——一律交人工：失败多半是通道那边的设置问题，
     * 自动重试只会一遍遍撞同一堵墙，结果不明的更不能再退一次。</p>
     */
    List<Long> findUnappliedPaymentsNeverRefunded(int limit);

    /**
     * 早于 {@code before} 仍是 PROCESSING 的退款：调通道的途中进程挂了，没人知道通道那边退没退。
     * 由定时任务改成 UNKNOWN 交人工核对。
     */
    List<Refund> findProcessingBefore(Instant before, int limit);
}
