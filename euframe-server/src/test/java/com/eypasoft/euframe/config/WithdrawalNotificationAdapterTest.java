package com.eypasoft.euframe.config;

import com.eypasoft.euframe.commerce.settlement.application.port.out.WithdrawalNotificationPort.Event;
import com.eypasoft.euframe.commerce.settlement.application.port.out.WithdrawalNotificationPort.WithdrawalNotice;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class WithdrawalNotificationAdapterTest {

    private final NotificationService notifications = mock(NotificationService.class);
    private final WithdrawalNotificationAdapter adapter = new WithdrawalNotificationAdapter(notifications,
            new AfterCommitSideEffects(mock(PlatformTransactionManager.class)));

    @Test
    void aPaidWithdrawalTellsTheShopkeeperTheReference() {
        adapter.publish(new WithdrawalNotice(31L, 7L, "WD20261020080000ab12cd34", Event.MERCHANT_WITHDRAWAL_PAID,
                new BigDecimal("200.00"), "2026102022001"));

        // 系统身份、目标是这笔提现；同一笔提现的同一件事只通知一次
        verify(notifications).record(31L, "MERCHANT_WITHDRAWAL_PAID", null, "WITHDRAWAL", "7",
                Map.of("withdrawalNo", "WD20261020080000ab12cd34", "amount", "200.00",
                        "paymentReference", "2026102022001"),
                "withdrawal:7:MERCHANT_WITHDRAWAL_PAID");
    }

    @Test
    void aRejectedWithdrawalTellsTheShopkeeperWhy() {
        adapter.publish(new WithdrawalNotice(31L, 8L, "WD20261020080000ef56ab78", Event.MERCHANT_WITHDRAWAL_REJECTED,
                new BigDecimal("475.00"), "开户行与卡号不符"));

        verify(notifications).record(31L, "MERCHANT_WITHDRAWAL_REJECTED", null, "WITHDRAWAL", "8",
                Map.of("withdrawalNo", "WD20261020080000ef56ab78", "amount", "475.00", "reason", "开户行与卡号不符"),
                "withdrawal:8:MERCHANT_WITHDRAWAL_REJECTED");
    }
}
