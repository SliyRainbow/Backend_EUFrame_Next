package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** {@code commerce.merchant_event} 的持久化映射。只追加，不更新——处置记录不该有 setter。 */
@Entity
@Table(name = "merchant_event", schema = "commerce")
class MerchantEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "merchant_id", nullable = false, updatable = false)
    private Long merchantId;

    @Column(name = "action", nullable = false, updatable = false, length = 24)
    private String action;

    @Column(name = "from_value", nullable = false, updatable = false, length = 32)
    private String fromValue;

    @Column(name = "to_value", nullable = false, updatable = false, length = 32)
    private String toValue;

    @Column(name = "actor_user_id", nullable = false, updatable = false)
    private Long actorUserId;

    @Column(name = "reason", updatable = false, length = 500)
    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    protected MerchantEventEntity() {
        // JPA 要求的无参构造
    }

    MerchantEventEntity(Long merchantId, String action, String fromValue, String toValue, Long actorUserId,
                        String reason) {
        this.merchantId = merchantId;
        this.action = action;
        this.fromValue = fromValue;
        this.toValue = toValue;
        this.actorUserId = actorUserId;
        this.reason = reason;
    }

    Long getId() {
        return id;
    }

    Long getMerchantId() {
        return merchantId;
    }

    String getAction() {
        return action;
    }

    String getFromValue() {
        return fromValue;
    }

    String getToValue() {
        return toValue;
    }

    Long getActorUserId() {
        return actorUserId;
    }

    String getReason() {
        return reason;
    }

    Instant getCreatedAt() {
        return createdAt;
    }
}
