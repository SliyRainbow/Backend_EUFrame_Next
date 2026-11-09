package com.eypasoft.euframe.commerce.payment.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import java.math.BigDecimal;
import java.time.Instant;

public interface WalletRechargeHistoryPort {
    PageResult<Recharge> findByUser(long userId, PageWindow window);

    record Recharge(long id, String payNo, String status, BigDecimal amount, String channel,
                    Instant createdAt, Instant paidAt) { }
}
