package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;

/** {@code commerce.merchant_shipping_policy} 的持久化映射。主键就是店铺 id：一家店一份。 */
@Entity
@Table(name = "merchant_shipping_policy", schema = "commerce")
class MerchantShippingPolicyEntity {

    @Id
    @Column(name = "merchant_id", nullable = false, updatable = false)
    private Long merchantId;

    @Column(name = "fee_amount", nullable = false)
    private BigDecimal feeAmount;

    @Column(name = "fee_points", nullable = false)
    private Long feePoints;

    @Column(name = "free_over_amount")
    private BigDecimal freeOverAmount;

    @Column(name = "free_over_points")
    private Long freeOverPoints;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected MerchantShippingPolicyEntity() {
        // JPA 要求的无参构造
    }

    MerchantShippingPolicyEntity(Long merchantId) {
        this.merchantId = merchantId;
    }

    void apply(BigDecimal feeAmount, long feePoints, BigDecimal freeOverAmount, Long freeOverPoints,
               Instant updatedAt) {
        this.feeAmount = feeAmount;
        this.feePoints = feePoints;
        this.freeOverAmount = freeOverAmount;
        this.freeOverPoints = freeOverPoints;
        this.updatedAt = updatedAt;
    }

    Long getMerchantId() {
        return merchantId;
    }

    BigDecimal getFeeAmount() {
        return feeAmount;
    }

    Long getFeePoints() {
        return feePoints;
    }

    BigDecimal getFreeOverAmount() {
        return freeOverAmount;
    }

    Long getFreeOverPoints() {
        return freeOverPoints;
    }
}
