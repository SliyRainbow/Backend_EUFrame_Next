package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** {@code commerce.order_event} 的持久化映射。只追加，不更新——审计轨迹不该有 setter。 */
@Entity
@Table(name = "order_event", schema = "commerce")
public class OrderEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private Long orderId;

    @Column(name = "from_status", updatable = false, length = 24)
    private String fromStatus;

    @Column(name = "to_status", nullable = false, updatable = false, length = 24)
    private String toStatus;

    @Column(name = "actor_type", nullable = false, updatable = false, length = 16)
    private String actorType;

    @Column(name = "actor_id", updatable = false)
    private Long actorId;

    @Column(name = "note", updatable = false, length = 300)
    private String note;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    protected OrderEventEntity() {
        // JPA 要求的无参构造
    }

    OrderEventEntity(Long orderId, String fromStatus, String toStatus, String actorType,
                     Long actorId, String note) {
        this.orderId = orderId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.actorType = actorType;
        this.actorId = actorId;
        this.note = note;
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

    Instant getCreatedAt() {
        return createdAt;
    }
}
