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

/** {@code commerce.payment_attempt} 的持久化映射。只在适配器层出现。 */
@Entity
@Table(name = "payment_attempt", schema = "commerce")
public class PaymentAttemptEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "pay_no", nullable = false, updatable = false, length = 40)
    private String payNo;

    @Column(name = "order_id", nullable = false, updatable = false)
    private Long orderId;

    @Column(name = "channel", nullable = false, updatable = false, length = 16)
    private String channel;

    @Column(name = "amount", nullable = false, updatable = false)
    private BigDecimal amount;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "channel_trade_no", length = 64)
    private String channelTradeNo;

    @Column(name = "raw_notify", columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> rawNotify;

    @Column(name = "notify_count", nullable = false)
    private Integer notifyCount;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    @Column(name = "paid_at")
    private Instant paidAt;

    /** 乐观锁：异步通知与主动补单撞同一笔尝试时，后提交的失败而不是静默覆盖。 */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected PaymentAttemptEntity() {
        // JPA 要求的无参构造
    }

    PaymentAttemptEntity(String payNo, Long orderId, String channel, BigDecimal amount) {
        this.payNo = payNo;
        this.orderId = orderId;
        this.channel = channel;
        this.amount = amount;
    }

    Long getId() {
        return id;
    }

    String getPayNo() {
        return payNo;
    }

    Long getOrderId() {
        return orderId;
    }

    String getChannel() {
        return channel;
    }

    BigDecimal getAmount() {
        return amount;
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

    Instant getPaidAt() {
        return paidAt;
    }

    void setPaidAt(Instant paidAt) {
        this.paidAt = paidAt;
    }
}
