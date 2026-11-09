package com.eypasoft.euframe.account.application;

import java.math.BigDecimal;
import java.time.Instant;

/** Balance changes and recharge progress share one timeline; an unsettled recharge has no balance change. */
public record WalletRecordView(String id, long userId, String type, BigDecimal amount, BigDecimal balanceAfter,
                               String description, Instant createTime, Recharge recharge) {
    public record Recharge(String payNo, String status, String channel, BigDecimal amount) { }
}
