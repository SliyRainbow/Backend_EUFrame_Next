package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/** {@code commerce.after_sale_event_evidence} 的持久化映射。只追加，不更新。 */
@Entity
@Table(name = "after_sale_event_evidence", schema = "commerce")
@IdClass(AfterSaleEventEvidenceEntity.Key.class)
class AfterSaleEventEvidenceEntity {

    @Id
    @Column(name = "event_id", nullable = false, updatable = false)
    private Long eventId;

    @Id
    @Column(name = "media_asset_id", nullable = false, updatable = false)
    private Long mediaAssetId;

    @Column(name = "sort_order", nullable = false, updatable = false)
    private short sortOrder;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    protected AfterSaleEventEvidenceEntity() {
        // JPA 要求的无参构造
    }

    AfterSaleEventEvidenceEntity(Long eventId, Long mediaAssetId, short sortOrder) {
        this.eventId = eventId;
        this.mediaAssetId = mediaAssetId;
        this.sortOrder = sortOrder;
    }

    Long getEventId() {
        return eventId;
    }

    Long getMediaAssetId() {
        return mediaAssetId;
    }

    short getSortOrder() {
        return sortOrder;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    static final class Key implements Serializable {
        private Long eventId;
        private Long mediaAssetId;

        Key() {
        }

        Key(Long eventId, Long mediaAssetId) {
            this.eventId = eventId;
            this.mediaAssetId = mediaAssetId;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Key key)) return false;
            return Objects.equals(eventId, key.eventId) && Objects.equals(mediaAssetId, key.mediaAssetId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(eventId, mediaAssetId);
        }
    }
}
