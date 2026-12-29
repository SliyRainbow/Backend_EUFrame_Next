package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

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

/** JPA entity for {@code commerce.payment_group}. */
@Entity
@Table(name = "payment_group", schema = "commerce")
public class PaymentGroupEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "out_trade_no", nullable = false, updatable = false, length = 40)
    private String outTradeNo;

    @Column(name = "buyer_user_id", nullable = false, updatable = false)
    private Long buyerUserId;

    @Column(name = "channel", nullable = false, updatable = false, length = 16)
    private String channel;

    @Column(name = "total_amount", nullable = false, updatable = false)
    private BigDecimal totalAmount;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "channel_trade_no", length = 64)
    private String channelTradeNo;

    @Column(name = "raw_notify", columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> rawNotify;

    @Column(name = "notify_count", nullable = false)
    private Integer notifyCount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected PaymentGroupEntity() {
        // Required by JPA
    }

    PaymentGroupEntity(String outTradeNo, Long buyerUserId, String channel,
                       BigDecimal totalAmount, Instant createdAt) {
        this.outTradeNo = outTradeNo;
        this.buyerUserId = buyerUserId;
        this.channel = channel;
        this.totalAmount = totalAmount;
        this.createdAt = createdAt;
    }

    Long getId() {
        return id;
    }

    String getOutTradeNo() {
        return outTradeNo;
    }

    Long getBuyerUserId() {
        return buyerUserId;
    }

    String getChannel() {
        return channel;
    }

    BigDecimal getTotalAmount() {
        return totalAmount;
    }

    String getStatus() {
        return status;
    }

    void setStatus(String status) {
        this.status = status;
    }

    String getChannelTradeNo() {
        return channelTradeNo;
    }

    void setChannelTradeNo(String channelTradeNo) {
        this.channelTradeNo = channelTradeNo;
    }

    Map<String, Object> getRawNotify() {
        return rawNotify;
    }

    void setRawNotify(Map<String, Object> rawNotify) {
        this.rawNotify = rawNotify;
    }

    Integer getNotifyCount() {
        return notifyCount;
    }

    void setNotifyCount(Integer notifyCount) {
        this.notifyCount = notifyCount;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    Instant getPaidAt() {
        return paidAt;
    }

    void setPaidAt(Instant paidAt) {
        this.paidAt = paidAt;
    }

    Instant getCancelledAt() {
        return cancelledAt;
    }

    void setCancelledAt(Instant cancelledAt) {
        this.cancelledAt = cancelledAt;
    }
}
