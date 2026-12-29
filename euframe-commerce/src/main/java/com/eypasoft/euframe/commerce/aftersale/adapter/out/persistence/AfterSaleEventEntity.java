package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** {@code commerce.after_sale_event} 的持久化映射。只追加，不更新。 */
@Entity
@Table(name = "after_sale_event", schema = "commerce")
class AfterSaleEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "after_sale_id", nullable = false, updatable = false)
    private Long afterSaleId;

    @Column(name = "from_status", updatable = false, length = 24)
    private String fromStatus;

    @Column(name = "to_status", nullable = false, updatable = false, length = 24)
    private String toStatus;

    @Column(name = "actor_type", nullable = false, updatable = false, length = 16)
    private String actorType;

    @Column(name = "actor_id", updatable = false)
    private Long actorId;

    @Column(name = "note", updatable = false, length = 500)
    private String note;

    @Column(name = "refund_progress", updatable = false, length = 16)
    private String refundProgress;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    protected AfterSaleEventEntity() {
        // JPA 要求的无参构造
    }

    AfterSaleEventEntity(Long afterSaleId, String fromStatus, String toStatus, String actorType, Long actorId,
                         String note, String refundProgress) {
        this.afterSaleId = afterSaleId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.actorType = actorType;
        this.actorId = actorId;
        this.note = note;
        this.refundProgress = refundProgress;
    }

    Long getId() {
        return id;
    }

    String getFromStatus() {
        return fromStatus;
    }

    String getToStatus() {
        return toStatus;
    }

    String getActorType() {
        return actorType;
    }

    Long getActorId() {
        return actorId;
    }

    String getNote() {
        return note;
    }

    String getRefundProgress() {
        return refundProgress;
    }

    Instant getCreatedAt() {
        return createdAt;
    }
}
