package com.eypasoft.euframe.commerce.payment.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Combined online cash payment group linking one gateway trade number ({@code out_trade_no})
 * to one or more {@code PENDING_PAYMENT} cash-payable Mall orders owned by the same buyer.
 *
 * <p>Each order's exact cash share is recorded on creation so atomic group settlement can
 * persist per-order {@link PaymentAttempt} receipts and independent per-order refunds continue
 * working cleanly.</p>
 */
public final class PaymentGroup {

    public static final long UNSAVED_ID = 0L;

    private final long id;
    private final String outTradeNo;
    private final long buyerUserId;
    private final String channel;
    private final BigDecimal totalAmount;
    private final List<PaymentGroupOrder> orders;
    private final Instant createdAt;

    private PaymentGroupStatus status;
    private String channelTradeNo;
    private Map<String, Object> rawNotify;
    private int notifyCount;
    private Instant paidAt;
    private Instant cancelledAt;

    private PaymentGroup(long id, String outTradeNo, long buyerUserId, String channel,
                         BigDecimal totalAmount, List<PaymentGroupOrder> orders,
                         PaymentGroupStatus status, String channelTradeNo,
                         Map<String, Object> rawNotify, int notifyCount,
                         Instant createdAt, Instant paidAt, Instant cancelledAt) {
        if (buyerUserId <= 0) {
            throw new IllegalArgumentException("buyerUserId must be positive");
        }
        if (orders == null || orders.isEmpty()) {
            throw new IllegalArgumentException("payment group requires at least one order");
        }
        Set<Long> seen = new HashSet<>();
        BigDecimal sum = BigDecimal.ZERO;
        for (PaymentGroupOrder item : orders) {
            Objects.requireNonNull(item, "group order");
            if (!seen.add(item.orderId())) {
                throw new IllegalArgumentException("duplicate orderId in payment group: " + item.orderId());
            }
            sum = sum.add(item.shareAmount());
        }
        Objects.requireNonNull(totalAmount, "totalAmount");
        if (totalAmount.signum() <= 0 || totalAmount.compareTo(sum) != 0) {
            throw new IllegalArgumentException("totalAmount must equal the sum of order share amounts");
        }
        this.id = id;
        this.outTradeNo = Objects.requireNonNull(outTradeNo, "outTradeNo");
        this.buyerUserId = buyerUserId;
        this.channel = Objects.requireNonNull(channel, "channel");
        this.totalAmount = totalAmount;
        this.orders = List.copyOf(orders);
        this.status = Objects.requireNonNull(status, "status");
        this.channelTradeNo = channelTradeNo;
        this.rawNotify = rawNotify == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(rawNotify));
        this.notifyCount = notifyCount;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.paidAt = paidAt;
        this.cancelledAt = cancelledAt;
    }

    /** Creates a new unpaid payment group for the given buyer and cash-payable Mall orders. */
    public static PaymentGroup create(String outTradeNo, long buyerUserId,
                                      List<PaymentGroupOrder> orders, Instant now) {
        if (orders == null || orders.isEmpty()) {
            throw new IllegalArgumentException("payment group requires at least one order");
        }
        BigDecimal total = orders.stream()
                .map(PaymentGroupOrder::shareAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new PaymentGroup(UNSAVED_ID, outTradeNo, buyerUserId, "EPAY", total, orders,
                PaymentGroupStatus.CREATED, null, null, 0, now, null, null);
    }

    /** Reconstructs a persisted payment group. For persistence adapters only. */
    public static PaymentGroup rehydrate(long id, String outTradeNo, long buyerUserId, String channel,
                                         BigDecimal totalAmount, List<PaymentGroupOrder> orders,
                                         PaymentGroupStatus status, String channelTradeNo,
                                         Map<String, Object> rawNotify, int notifyCount,
                                         Instant createdAt, Instant paidAt, Instant cancelledAt) {
        if (id <= 0) {
            throw new IllegalArgumentException("rehydrated payment group needs a persisted id");
        }
        return new PaymentGroup(id, outTradeNo, buyerUserId, channel, totalAmount, orders,
                status, channelTradeNo, rawNotify, notifyCount, createdAt, paidAt, cancelledAt);
    }

    /**
     * Marks the group as settled when all member orders were atomically marked {@code PAID}.
     * Idempotent when already {@code PAID}.
     */
    public void settle(String tradeNo, Map<String, Object> raw, Instant now) {
        if (status == PaymentGroupStatus.PAID) {
            return;
        }
        if (status != PaymentGroupStatus.CREATED) {
            throw new BusinessException(409, "commerce.payment.invalid_transition", "当前状态的合并支付单不能结算");
        }
        receive(PaymentGroupStatus.PAID, tradeNo, raw, now);
    }

    /**
     * Invalidates an unpaid payment group before payment (e.g., when a member order is cancelled
     * or paid separately) so a stale combined total can never settle orders.
     */
    public void cancel(Instant now) {
        if (status == PaymentGroupStatus.CANCELLED) {
            return;
        }
        if (status != PaymentGroupStatus.CREATED) {
            throw new IllegalStateException("payment group that received money cannot be cancelled: " + id);
        }
        this.status = PaymentGroupStatus.CANCELLED;
        this.cancelledAt = Objects.requireNonNull(now, "now");
    }

    /**
     * Records money received at the gateway when the group can no longer settle its orders
     * (already cancelled or at least one member order left {@code PENDING_PAYMENT}).
     */
    public void recordUnapplied(String tradeNo, Map<String, Object> raw, Instant now) {
        if (status == PaymentGroupStatus.UNAPPLIED) {
            return;
        }
        if (hasReceivedMoney()) {
            throw new IllegalStateException("payment group already holds a received payment: " + id);
        }
        this.cancelledAt = null;
        receive(PaymentGroupStatus.UNAPPLIED, tradeNo, raw, now);
    }

    /** Records an unsettled callback (e.g., amount mismatch or non-success trade status). */
    public void recordNotify(Map<String, Object> raw) {
        this.notifyCount++;
        if (hasReceivedMoney()) {
            return;
        }
        this.rawNotify = raw == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(raw));
    }

    private void receive(PaymentGroupStatus received, String tradeNo, Map<String, Object> raw, Instant now) {
        if (tradeNo == null || tradeNo.isBlank()) {
            throw new IllegalArgumentException("received payment group needs a channel trade number");
        }
        this.status = received;
        this.channelTradeNo = tradeNo;
        this.rawNotify = raw == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(raw));
        this.notifyCount++;
        this.paidAt = Objects.requireNonNull(now, "now");
    }

    public boolean isOpen() {
        return status == PaymentGroupStatus.CREATED;
    }

    public boolean hasReceivedMoney() {
        return status == PaymentGroupStatus.PAID || status == PaymentGroupStatus.UNAPPLIED;
    }

    public boolean hasRecordedTrade(String tradeNo) {
        return hasReceivedMoney() && Objects.equals(channelTradeNo, tradeNo);
    }

    public List<Long> orderIds() {
        return orders.stream().map(PaymentGroupOrder::orderId).toList();
    }

    public long id() {
        return id;
    }

    public String outTradeNo() {
        return outTradeNo;
    }

    public long buyerUserId() {
        return buyerUserId;
    }

    public String channel() {
        return channel;
    }

    public BigDecimal totalAmount() {
        return totalAmount;
    }

    public List<PaymentGroupOrder> orders() {
        return orders;
    }

    public PaymentGroupStatus status() {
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

    public Instant createdAt() {
        return createdAt;
    }

    public Instant paidAt() {
        return paidAt;
    }

    public Instant cancelledAt() {
        return cancelledAt;
    }
}
