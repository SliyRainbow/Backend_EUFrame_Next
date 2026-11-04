package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/** {@code commerce.spend_discount} 的持久化映射：一家店一份；档位在从表 {@code spend_discount_tier}，由适配器整份替换。 */
@Entity
@Table(name = "spend_discount", schema = "commerce")
class SpendDiscountEntity {

    @Id
    @Column(name = "merchant_id", nullable = false, updatable = false)
    private Long merchantId;

    @Column(name = "starts_at")
    private Instant startsAt;

    @Column(name = "ends_at")
    private Instant endsAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected SpendDiscountEntity() {
        // JPA 要求的无参构造
    }

    SpendDiscountEntity(Long merchantId) {
        this.merchantId = merchantId;
    }

    void apply(Instant startsAt, Instant endsAt, Instant updatedAt) {
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.updatedAt = updatedAt;
    }

    Long getMerchantId() {
        return merchantId;
    }

    Instant getStartsAt() {
        return startsAt;
    }

    Instant getEndsAt() {
        return endsAt;
    }

}
