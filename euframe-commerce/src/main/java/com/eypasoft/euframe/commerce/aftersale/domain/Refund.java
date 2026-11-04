package com.eypasoft.euframe.commerce.aftersale.domain;

import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 一笔退款的执行记录：退什么（积分、余额，或某一笔现金收款）、退了多少、结果如何。
 *
 * <p>退款单号同时是钱包的幂等键：积分、余额的退款重放不会入账两次。现金退款的通道协议没有我们的单号，
 * 防重全靠「同一笔收款至多一笔没失败的退款」（{@code uk_refund_attempt_live}）与「结果不明不重试」。</p>
 *
 * <p>记录近乎不可变：退什么、退多少一旦写下不改，变的只有执行状态与结果。</p>
 */
public final class Refund {

    public static final long UNSAVED_ID = 0L;
    public static final int FAILURE_REASON_MAX_LENGTH = 300;
    /** 人工核对的依据：要写进售后与订单的留痕，留够余量。 */
    public static final int RESOLUTION_NOTE_MAX_LENGTH = 200;

    private final long id;
    private final String refundNo;
    private final long orderId;
    private final Long afterSaleId;
    private final Long paymentAttemptId;
    private final PaymentMethod method;
    private final BigDecimal amount;
    private final Long points;
    private final Instant createdAt;
    private RefundStatus status;
    private Map<String, Object> channelResponse;
    private String failureReason;
    private Instant finishedAt;

    private Refund(long id, String refundNo, long orderId, Long afterSaleId, Long paymentAttemptId,
                   PaymentMethod method, BigDecimal amount, Long points, RefundStatus status,
                   Map<String, Object> channelResponse, String failureReason, Instant createdAt, Instant finishedAt) {
        this.id = id;
        this.refundNo = Objects.requireNonNull(refundNo, "refundNo");
        this.orderId = orderId;
        this.afterSaleId = afterSaleId;
        this.paymentAttemptId = paymentAttemptId;
        this.method = Objects.requireNonNull(method, "method");
        this.amount = amount;
        this.points = points;
        this.status = Objects.requireNonNull(status, "status");
        this.channelResponse = copy(channelResponse);
        this.failureReason = failureReason;
        this.createdAt = createdAt;
        this.finishedAt = finishedAt;
    }

    /** 售后退款：积分付的单退积分。 */
    public static Refund ofPoints(String refundNo, long orderId, long afterSaleId, long points, Instant now) {
        if (points <= 0) throw new IllegalArgumentException("refunded points must be positive");
        return new Refund(UNSAVED_ID, refundNo, orderId, afterSaleId, null, PaymentMethod.POINTS, null, points,
                RefundStatus.PROCESSING, null, null, Objects.requireNonNull(now, "now"), null);
    }

    /** 售后退款：余额付的单退回余额。 */
    public static Refund ofBalance(String refundNo, long orderId, long afterSaleId, BigDecimal amount, Instant now) {
        return new Refund(UNSAVED_ID, refundNo, orderId, afterSaleId, null, PaymentMethod.BALANCE,
                requirePositive(amount), null, RefundStatus.PROCESSING, null, null,
                Objects.requireNonNull(now, "now"), null);
    }

    /**
     * 现金退款：凭某一笔收款的渠道流水号原路退回。
     *
     * @param afterSaleId 售后退款时是售后单；退回没能入账的现金时为 null
     */
    public static Refund ofCash(String refundNo, long orderId, Long afterSaleId, long paymentAttemptId,
                                BigDecimal amount, Instant now) {
        return new Refund(UNSAVED_ID, refundNo, orderId, afterSaleId, paymentAttemptId, PaymentMethod.CASH,
                requirePositive(amount), null, RefundStatus.PROCESSING, null, null,
                Objects.requireNonNull(now, "now"), null);
    }

    /** 从存储重建。适配器专用。 */
    public static Refund rehydrate(long id, String refundNo, long orderId, Long afterSaleId, Long paymentAttemptId,
                                   PaymentMethod method, BigDecimal amount, Long points, RefundStatus status,
                                   Map<String, Object> channelResponse, String failureReason, Instant createdAt,
                                   Instant finishedAt) {
        if (id <= 0) throw new IllegalArgumentException("rehydrated refund needs a persisted id");
        return new Refund(id, refundNo, orderId, afterSaleId, paymentAttemptId, method, amount, points, status,
                channelResponse, failureReason, createdAt, finishedAt);
    }

    /** 钱退回了。 */
    public void succeed(Map<String, Object> response, Instant now) {
        requireProcessing();
        this.status = RefundStatus.SUCCEEDED;
        this.channelResponse = copy(response);
        this.finishedAt = Objects.requireNonNull(now, "now");
    }

    /** 没退成，钱没动（通道明确拒绝）。 */
    public void fail(String reason, Map<String, Object> response, Instant now) {
        requireProcessing();
        this.status = RefundStatus.FAILED;
        this.failureReason = trimReason(reason);
        this.channelResponse = copy(response);
        this.finishedAt = Objects.requireNonNull(now, "now");
    }

    /** 不知道退没退成：留下能拿到的报文，等人工核对。 */
    public void markUnknown(String reason, Map<String, Object> response) {
        requireProcessing();
        this.status = RefundStatus.UNKNOWN;
        this.failureReason = trimReason(reason);
        this.channelResponse = copy(response);
    }

    /**
     * 人工核对的结论：到通道后台看过了，钱退了（或线下另行退了）就记 SUCCEEDED，确实没退就记 FAILED。
     * 结果不明的、和明确失败但已在通道后台手工退掉的，都走这里。依据必须写明——它是这笔钱的对账凭证。
     *
     * <p>记为已退时清掉原来的失败原因：这个字段只说明「为什么没退成」，那段经过留在售后与订单的留痕里。</p>
     */
    public void resolve(boolean refunded, String note, Instant now) {
        if (status != RefundStatus.UNKNOWN && !(refunded && status == RefundStatus.FAILED)) {
            throw new BusinessException(409, "commerce.refund.invalid_transition", "这笔退款不需要人工核对");
        }
        if (note == null || note.isBlank()) {
            throw new BusinessException(400, "commerce.refund.note_required", "请写明核对的结果与依据");
        }
        if (note.strip().length() > RESOLUTION_NOTE_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.refund.note_required",
                    "核对的依据最多 " + RESOLUTION_NOTE_MAX_LENGTH + " 字");
        }
        if (refunded) {
            this.status = RefundStatus.SUCCEEDED;
            this.failureReason = null;
        } else {
            this.status = RefundStatus.FAILED;
            this.failureReason = trimReason(note);
        }
        this.finishedAt = Objects.requireNonNull(now, "now");
    }

    public long id() {
        return id;
    }

    public String refundNo() {
        return refundNo;
    }

    public long orderId() {
        return orderId;
    }

    /** 售后单；退回没能入账的现金时为 null。 */
    public Long afterSaleId() {
        return afterSaleId;
    }

    /** 退的是哪一笔现金收款；积分、余额退款为 null。 */
    public Long paymentAttemptId() {
        return paymentAttemptId;
    }

    public PaymentMethod method() {
        return method;
    }

    /** 退回的钱；积分退款为 null。 */
    public BigDecimal amount() {
        return amount;
    }

    /** 退回的积分；余额与现金退款为 null。 */
    public Long points() {
        return points;
    }

    public RefundStatus status() {
        return status;
    }

    public Map<String, Object> channelResponse() {
        return channelResponse;
    }

    public String failureReason() {
        return failureReason;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant finishedAt() {
        return finishedAt;
    }

    private void requireProcessing() {
        if (status != RefundStatus.PROCESSING) {
            throw new IllegalStateException("refund already settled: " + refundNo);
        }
    }

    private static BigDecimal requirePositive(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) throw new IllegalArgumentException("refund amount must be positive");
        return amount;
    }

    private static String trimReason(String reason) {
        String trimmed = reason == null || reason.isBlank() ? "未说明原因" : reason.strip();
        return trimmed.length() <= FAILURE_REASON_MAX_LENGTH ? trimmed : trimmed.substring(0, FAILURE_REASON_MAX_LENGTH);
    }

    private static Map<String, Object> copy(Map<String, Object> raw) {
        return raw == null || raw.isEmpty() ? null : Collections.unmodifiableMap(new LinkedHashMap<>(raw));
    }
}
