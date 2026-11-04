package com.eypasoft.euframe.config;

import com.eypasoft.euframe.commerce.settlement.application.port.out.WithdrawalNotificationPort;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 提现办结 → 店主的站内通知；commerce 模块自身不依赖 message 模块。
 * 与订单通知同一套写法：主事务提交后独立记录，通知失败不影响提现。
 *
 * <p>通知类型就是事件名（MERCHANT_WITHDRAWAL_PAID / MERCHANT_WITHDRAWAL_REJECTED，以 MERCHANT_ 开头，
 * 前端据此跳商户后台），以系统身份发出。targetType 用 WITHDRAWAL、targetId 用提现 id；
 * payload 里是提现单号、金额，以及流水号或驳回原因。同一笔提现的同一件事只通知一次。</p>
 */
@Component
public class WithdrawalNotificationAdapter implements WithdrawalNotificationPort {
    private final NotificationService notifications;
    private final AfterCommitSideEffects sideEffects;

    public WithdrawalNotificationAdapter(NotificationService notifications, AfterCommitSideEffects sideEffects) {
        this.notifications = notifications;
        this.sideEffects = sideEffects;
    }

    @Override
    public void publish(WithdrawalNotice notice) {
        sideEffects.run("withdrawal-notification", () -> record(notice));
    }

    private void record(WithdrawalNotice notice) {
        String detailKey = notice.event() == Event.MERCHANT_WITHDRAWAL_PAID ? "paymentReference" : "reason";
        notifications.record(
                notice.recipientId(),
                notice.event().name(),
                null,
                "WITHDRAWAL",
                String.valueOf(notice.withdrawalId()),
                Map.of("withdrawalNo", notice.withdrawalNo(), "amount", notice.amount().toPlainString(),
                        detailKey, notice.detail()),
                "withdrawal:" + notice.withdrawalId() + ":" + notice.event().name());
    }
}
