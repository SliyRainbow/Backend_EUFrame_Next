package com.eypasoft.euframe.commerce.settlement.application.port.out;

import java.math.BigDecimal;

/**
 * 提现办结 → 店主的站内通知：钱打出去了，或被驳回（原因写给店主）。
 *
 * <p>commerce 不依赖 message 模块，桥接实现放在组合根（euframe-server），与订单通知同一套做法：
 * 主事务提交后尽力投递，投递失败不影响提现本身。</p>
 */
public interface WithdrawalNotificationPort {

    void publish(WithdrawalNotice notice);

    /**
     * @param recipientId 申请提现的店主
     * @param detail      已打款时是打款流水号或备注，驳回时是驳回原因
     */
    record WithdrawalNotice(long recipientId, long withdrawalId, String withdrawalNo, Event event, BigDecimal amount,
                            String detail) { }

    enum Event {
        /** 平台已打款 */
        MERCHANT_WITHDRAWAL_PAID,
        /** 平台驳回了提现，钱回到可提现 */
        MERCHANT_WITHDRAWAL_REJECTED
    }
}
