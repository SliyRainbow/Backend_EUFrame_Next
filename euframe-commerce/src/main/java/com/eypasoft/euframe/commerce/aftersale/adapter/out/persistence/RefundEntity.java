package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/** {@code commerce.refund} 的持久化映射。退什么、退多少写下就不改，变的只有执行状态与结果。 */
@Entity
@Table(name = "refund", schema = "commerce")
class RefundEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "refund_no", nullable = false, updatable = false, length = 40)
    private String refundNo;

    @Column(name = "order_id", nullable = false, updatable = false)
    private Long orderId;

    @Column(name = "after_sale_id", updatable = false)
    private Long afterSaleId;

    @Column(name = "payment_attempt_id", updatable = false)
    private Long paymentAttemptId;

    @Column(name = "method", nullable = false, updatable = false, length = 16)
    private String method;

    @Column(name = "amount", updatable = false)
    private BigDecimal amount;

    @Column(name = "points", updatable = false)
    private Long points;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "channel_response", columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> channelResponse;

    @Column(name = "failure_reason", length = 300)
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected RefundEntity() {
        // JPA 要求的无参构造
    }

    RefundEntity(String refundNo, Long orderId, Long afterSaleId, Long paymentAttemptId, String method,
                 BigDecimal amount, Long points, Instant createdAt) {
        this.refundNo = refundNo;
        this.orderId = orderId;
        this.afterSaleId = afterSaleId;
        this.paymentAttemptId = paymentAttemptId;
        this.method = method;
        this.amount = amount;
        this.points = points;
        this.createdAt = createdAt;
    }

    void apply(String status, Map<String, Object> channelResponse, String failureReason, Instant finishedAt) {
        this.status = status;
        this.channelResponse = channelResponse;
        this.failureReason = failureReason;
        this.finishedAt = finishedAt;
    }

    Long getId() {
        return id;
    }

    String getRefundNo() {
        return refundNo;
    }

    Long getOrderId() {
        return orderId;
    }

    Long getAfterSaleId() {
        return afterSaleId;
    }

    Long getPaymentAttemptId() {
        return paymentAttemptId;
    }

    String getMethod() {
        return method;
    }

    BigDecimal getAmount() {
        return amount;
    }

    Long getPoints() {
        return points;
    }

    String getStatus() {
        return status;
    }

    Map<String, Object> getChannelResponse() {
        return channelResponse;
    }

    String getFailureReason() {
        return failureReason;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    Instant getFinishedAt() {
        return finishedAt;
    }
}
