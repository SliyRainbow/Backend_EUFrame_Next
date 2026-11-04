package com.eypasoft.euframe.commerce.payment.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 一笔现金支付尝试：订单的一次渠道支付发起。
 *
 * <p>每次发起支付都是一笔新的尝试、一个新的单号（易支付同一个 out_trade_no 只收一次下单），
 * 所以一张订单可以同时有几笔进行中的尝试；但至多一笔结清订单，由 {@code uk_payment_attempt_order_paid}
 * 部分唯一索引兜底。状态机见 {@link PaymentAttemptStatus}。</p>
 *
 * <p>尝试近乎不可变：金额、单号、渠道流水号一旦写入不改。支付是对账凭证，
 * 原地改历史等于没有历史。允许的变化只有状态翻转与通知计数/原始报文的累积。</p>
 */
public final class PaymentAttempt {

    /** 未落库的新尝试用它占位。 */
    public static final long UNSAVED_ID = 0L;

    private final long id;
    private final String payNo;
    private final long orderId;
    private final String channel;
    private final BigDecimal amount;

    private PaymentAttemptStatus status;
    private String channelTradeNo;
    private Map<String, Object> rawNotify;
    private int notifyCount;
    private Instant paidAt;

    private PaymentAttempt(long id, String payNo, long orderId, String channel, BigDecimal amount,
                           PaymentAttemptStatus status, String channelTradeNo,
                           Map<String, Object> rawNotify, int notifyCount, Instant paidAt) {
        this.id = id;
        this.payNo = Objects.requireNonNull(payNo, "payNo");
        this.orderId = orderId;
        this.channel = Objects.requireNonNull(channel, "channel");
        this.amount = Objects.requireNonNull(amount, "amount");
        this.status = Objects.requireNonNull(status, "status");
        this.channelTradeNo = channelTradeNo;
        this.rawNotify = rawNotify == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(rawNotify));
        this.notifyCount = notifyCount;
        this.paidAt = paidAt;
    }

    /** 发起一笔支付尝试。 */
    public static PaymentAttempt create(String payNo, long orderId, BigDecimal amount) {
        if (orderId <= 0) throw new IllegalArgumentException("orderId must be positive");
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        return new PaymentAttempt(UNSAVED_ID, payNo, orderId, "EPAY", amount,
                PaymentAttemptStatus.CREATED, null, null, 0, null);
    }

    /** 从存储重建。适配器专用。 */
    public static PaymentAttempt rehydrate(long id, String payNo, long orderId, String channel,
                                           BigDecimal amount, PaymentAttemptStatus status,
                                           String channelTradeNo, Map<String, Object> rawNotify,
                                           int notifyCount, Instant paidAt) {
        if (id <= 0) throw new IllegalArgumentException("rehydrated attempt needs a persisted id");
        return new PaymentAttempt(id, payNo, orderId, channel, amount, status,
                channelTradeNo, rawNotify, notifyCount, paidAt);
    }

    /**
     * 通道收款，且这笔钱结清了订单。已 PAID 时幂等返回（渠道会重发通知，重复结算不该是错误）。
     *
     * <p>已关闭的尝试也能结清：关闭只表示不再主动向通道核对它（订单已离开待付，或链接开得太多被挤掉）。
     * 订单还待付时，旧链接上付的钱照样按订单金额结清它；订单不再待付时由调用方记成 {@link #recordUnapplied}。</p>
     */
    public void settle(String tradeNo, Map<String, Object> raw, Instant now) {
        if (status == PaymentAttemptStatus.PAID) return;
        if (hasReceivedMoney()) {
            throw new BusinessException(409, "commerce.payment.invalid_transition", "当前状态的支付尝试不能结算");
        }
        receive(PaymentAttemptStatus.PAID, tradeNo, raw, now);
    }

    /**
     * 通道收款，但订单那时已经不能再付（付清了或取消了）：记下这笔钱，它必须退回买家。
     * 重复通知幂等返回。
     */
    public void recordUnapplied(String tradeNo, Map<String, Object> raw, Instant now) {
        if (status == PaymentAttemptStatus.UNAPPLIED) return;
        if (hasReceivedMoney()) {
            throw new IllegalStateException("attempt already holds a received payment: " + id);
        }
        receive(PaymentAttemptStatus.UNAPPLIED, tradeNo, raw, now);
    }

    /** 没能入账的钱已原路退回。重复调用幂等；只有没能入账的钱谈得上退回。 */
    public void markReturned() {
        if (status == PaymentAttemptStatus.RETURNED) return;
        if (status != PaymentAttemptStatus.UNAPPLIED) {
            throw new IllegalStateException("only an unapplied payment can be returned: " + id);
        }
        this.status = PaymentAttemptStatus.RETURNED;
    }

    /**
     * 关闭：不再主动向通道核对这个链接——订单已付清或已取消，或这张单的链接开得太多、它被挤掉了。
     * 重复关闭幂等。之后到账的钱照样落账（见 {@link #settle}）。
     *
     * <p>收过钱的尝试不能关——那会把一笔到账的钱从账上抹掉。</p>
     */
    public void close() {
        if (status == PaymentAttemptStatus.CLOSED) return;
        if (status != PaymentAttemptStatus.CREATED) {
            throw new IllegalStateException("attempt that received money cannot be closed: " + id);
        }
        this.status = PaymentAttemptStatus.CLOSED;
    }

    /**
     * 记录一次未结算的通知（金额不符、非成功状态等）：留原始报文与计数，供对账复盘。
     *
     * <p>已经收到钱的尝试只计数、不换报文：那份收款报文是对账与退款的凭证，不能被之后的杂讯盖掉。</p>
     */
    public void recordNotify(Map<String, Object> raw) {
        this.notifyCount++;
        if (hasReceivedMoney()) return;
        this.rawNotify = raw == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(raw));
    }

    private void receive(PaymentAttemptStatus received, String tradeNo, Map<String, Object> raw, Instant now) {
        if (tradeNo == null || tradeNo.isBlank()) {
            throw new IllegalArgumentException("received payment needs a channel trade number");
        }
        this.status = received;
        this.channelTradeNo = tradeNo;
        this.rawNotify = raw == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(raw));
        this.notifyCount++;
        this.paidAt = Objects.requireNonNull(now, "now");
    }

    /** 进行中：链接还有效，买家付了款就能结清订单。 */
    public boolean isOpen() {
        return status == PaymentAttemptStatus.CREATED;
    }

    /** 通道已经收过这笔钱（不论是否结清了订单、是否已经退回）。 */
    public boolean hasReceivedMoney() {
        return status == PaymentAttemptStatus.PAID || status == PaymentAttemptStatus.UNAPPLIED
                || status == PaymentAttemptStatus.RETURNED;
    }

    /** 这笔渠道流水已经记在这笔尝试上：渠道重发的通知据此直接确认。 */
    public boolean hasRecordedTrade(String tradeNo) {
        return hasReceivedMoney() && Objects.equals(channelTradeNo, tradeNo);
    }

    public long id() {
        return id;
    }

    public String payNo() {
        return payNo;
    }

    public long orderId() {
        return orderId;
    }

    public String channel() {
        return channel;
    }

    public BigDecimal amount() {
        return amount;
    }

    public PaymentAttemptStatus status() {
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

    /** 通道收款时间；没收到钱时为 null。 */
    public Instant paidAt() {
        return paidAt;
    }
}
