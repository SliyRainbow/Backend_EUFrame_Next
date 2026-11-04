package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

/** {@code commerce.merchant_tier} 的只读映射。分级的增改随结算功能一起做，现在只供后台选择。 */
@Entity
@Table(name = "merchant_tier", schema = "commerce")
class MerchantTierEntity {

    @Id
    @Column(name = "code", nullable = false, updatable = false, length = 32)
    private String code;

    @Column(name = "display_name", nullable = false, updatable = false, length = 60)
    private String displayName;

    @Column(name = "commission_rate", nullable = false, updatable = false, precision = 6, scale = 4)
    private BigDecimal commissionRate;

    @Column(name = "description", updatable = false, length = 300)
    private String description;

    @Column(name = "position", nullable = false, updatable = false)
    private Integer position;

    protected MerchantTierEntity() {
        // JPA 要求的无参构造
    }

    String getCode() {
        return code;
    }

    String getDisplayName() {
        return displayName;
    }

    BigDecimal getCommissionRate() {
        return commissionRate;
    }

    String getDescription() {
        return description;
    }
}
