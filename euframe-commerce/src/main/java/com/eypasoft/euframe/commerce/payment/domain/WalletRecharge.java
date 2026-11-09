package com.eypasoft.euframe.commerce.payment.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Objects;

/**
 * 一笔余额充值单。
 *
 * <p>与 {@link PaymentAttempt} 同构但刻意分开：订单支付尝试挂在订单上
 * （一单一笔成功），充值单挂在用户上——同一用户可以充很多笔，没有「至多一笔」的规则。
 * 近乎不可变：金额、单号一旦写入不改，允许的变化只有状态翻转与通知累积。</p>
 */
public final class WalletRecharge {

    /** 未落库的新充值单用它占位。 */
    public static final long UNSAVED_ID = 0L;

    private final long id;
    private final String payNo;
    private final long userId;
    private final BigDecimal amount;
    private String channel = "EPAY";

    private WalletRechargeStatus status;
    private String channelTradeNo;
    private Map<String, Object> rawNotify;
    private int notifyCount;
    private Instant paidAt;

    private WalletRecharge(long id, String payNo, long userId, BigDecimal amount,
                           WalletRechargeStatus status, String channelTradeNo,
                           Map<String, Object> rawNotify, int notifyCount, Instant paidAt) {
        this.id = id;
        this.payNo = Objects.requireNonNull(payNo, "payNo");
        this.userId = userId;
        this.amount = Objects.requireNonNull(amount, "amount");
        this.status = Objects.requireNonNull(status, "status");
        this.channelTradeNo = channelTradeNo;
        this.rawNotify = rawNotify == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(rawNotify));
        this.notifyCount = notifyCount;
        this.paidAt = paidAt;
    }

    /** 发起一笔充值。 */
    public static WalletRecharge create(String payNo, long userId, BigDecimal amount) {
        if (userId <= 0) throw new IllegalArgumentException("userId must be positive");
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        return new WalletRecharge(UNSAVED_ID, payNo, userId, amount,
                WalletRechargeStatus.CREATED, null, null, 0, null);
    }

    /** 从存储重建。适配器专用。 */
    public static WalletRecharge rehydrate(long id, String payNo, long userId, BigDecimal amount,
                                           WalletRechargeStatus status, String channelTradeNo,
                                           Map<String, Object> rawNotify, int notifyCount, Instant paidAt) {
        if (id <= 0) throw new IllegalArgumentException("rehydrated recharge needs a persisted id");
        return new WalletRecharge(id, payNo, userId, amount, status,
                channelTradeNo, rawNotify, notifyCount, paidAt);
    }

    public static WalletRecharge rehydrate(long id, String payNo, long userId, BigDecimal amount,
                                           WalletRechargeStatus status, String channelTradeNo,
                                           Map<String, Object> rawNotify, int notifyCount, Instant paidAt, String channel) {
        WalletRecharge recharge = rehydrate(id, payNo, userId, amount, status, channelTradeNo, rawNotify, notifyCount, paidAt);
        recharge.channel = Objects.requireNonNull(channel, "channel");
        return recharge;
    }

    public String channel() {
        return channel;
    }

    /** 结算成功。已 PAID 时幂等返回（渠道重发通知是常态）。 */
    public void markPaid(String tradeNo, Map<String, Object> raw, Instant now) {
        if (status == WalletRechargeStatus.PAID) return;
        if (status != WalletRechargeStatus.CREATED) throw new IllegalStateException("recharge is already closed");
        this.status = WalletRechargeStatus.PAID;
        this.channelTradeNo = tradeNo;
        this.rawNotify = raw == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(raw));
        this.notifyCount++;
        this.paidAt = Objects.requireNonNull(now, "now");
    }

    /** 记录一次未结算的通知：留原始报文与计数，供对账复盘。 */
    public void recordNotify(Map<String, Object> raw) {
        this.rawNotify = raw == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(raw));
        this.notifyCount++;
    }

    public boolean isPaid() {
        return status == WalletRechargeStatus.PAID;
    }

    public long id() {
        return id;
    }

    public String payNo() {
        return payNo;
    }

    public long userId() {
        return userId;
    }

    public BigDecimal amount() {
        return amount;
    }

    public WalletRechargeStatus status() {
        return status;
    }

    public String channelTradeNo() {
        return channelTradeNo;
    }

    public Map<String, Object> rawNotify() {
        return rawNotify;
    }

    public int notifyCount() {
        return notifyCount;
    }

    public Instant paidAt() {
        return paidAt;
    }
}
