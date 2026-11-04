package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Objects;

/** {@code commerce.spend_discount_tier}：满减的一档，主键是（店铺、门槛）——同一门槛只能有一档。 */
@Entity
@Table(name = "spend_discount_tier", schema = "commerce")
@IdClass(SpendDiscountTierEntity.Key.class)
class SpendDiscountTierEntity {

    @Id
    @Column(name = "merchant_id", nullable = false, updatable = false)
    private Long merchantId;

    @Id
    @Column(name = "threshold_amount", nullable = false, updatable = false)
    private BigDecimal thresholdAmount;

    @Column(name = "discount_amount", nullable = false, updatable = false)
    private BigDecimal discountAmount;

    protected SpendDiscountTierEntity() {
        // JPA 要求的无参构造
    }

    SpendDiscountTierEntity(Long merchantId, BigDecimal thresholdAmount, BigDecimal discountAmount) {
        this.merchantId = merchantId;
        this.thresholdAmount = thresholdAmount;
        this.discountAmount = discountAmount;
    }

    Long getMerchantId() {
        return merchantId;
    }

    BigDecimal getThresholdAmount() {
        return thresholdAmount;
    }

    BigDecimal getDiscountAmount() {
        return discountAmount;
    }

    /** 复合主键。 */
    static class Key implements Serializable {
        private Long merchantId;
        private BigDecimal thresholdAmount;

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && Objects.equals(merchantId, key.merchantId)
                    && thresholdAmount != null && key.thresholdAmount != null
                    && thresholdAmount.compareTo(key.thresholdAmount) == 0;
        }

        @Override
        public int hashCode() {
            return Objects.hash(merchantId, thresholdAmount == null ? null : thresholdAmount.stripTrailingZeros());
        }
    }
}
