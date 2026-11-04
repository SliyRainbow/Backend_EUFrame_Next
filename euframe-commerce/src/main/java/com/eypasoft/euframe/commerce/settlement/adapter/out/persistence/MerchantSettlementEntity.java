package com.eypasoft.euframe.commerce.settlement.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

/** {@code commerce.merchant_settlement} 的持久化映射。写下即定稿，所有列都不更新。 */
@Entity
@Table(name = "merchant_settlement", schema = "commerce")
class MerchantSettlementEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private Long orderId;

    @Column(name = "merchant_id", nullable = false, updatable = false)
    private Long merchantId;

    @Column(name = "payment_method", nullable = false, updatable = false, length = 16)
    private String paymentMethod;

    @Column(name = "gross_amount", updatable = false)
    private BigDecimal grossAmount;

    @Column(name = "shipping_amount", updatable = false)
    private BigDecimal shippingAmount;

    @Column(name = "commission_rate", updatable = false)
    private BigDecimal commissionRate;

    @Column(name = "commission_amount", updatable = false)
    private BigDecimal commissionAmount;

    @Column(name = "net_amount", updatable = false)
    private BigDecimal netAmount;

    @Column(name = "points", updatable = false)
    private Long points;

    @Column(name = "settled_at", nullable = false, updatable = false)
    private Instant settledAt;

    protected MerchantSettlementEntity() {
        // JPA 要求的无参构造
    }

    MerchantSettlementEntity(Long orderId, Long merchantId, String paymentMethod, BigDecimal grossAmount,
                             BigDecimal shippingAmount, BigDecimal commissionRate, BigDecimal commissionAmount,
                             BigDecimal netAmount, Long points, Instant settledAt) {
        this.orderId = orderId;
        this.merchantId = merchantId;
        this.paymentMethod = paymentMethod;
        this.grossAmount = grossAmount;
        this.shippingAmount = shippingAmount;
        this.commissionRate = commissionRate;
        this.commissionAmount = commissionAmount;
        this.netAmount = netAmount;
        this.points = points;
        this.settledAt = settledAt;
    }

    Long getId() {
        return id;
    }

    Long getOrderId() {
        return orderId;
    }

    Long getMerchantId() {
        return merchantId;
    }

    String getPaymentMethod() {
        return paymentMethod;
    }

    BigDecimal getGrossAmount() {
        return grossAmount;
    }

    BigDecimal getShippingAmount() {
        return shippingAmount;
    }

    BigDecimal getCommissionRate() {
        return commissionRate;
    }

    BigDecimal getCommissionAmount() {
        return commissionAmount;
    }

    BigDecimal getNetAmount() {
        return netAmount;
    }

    Long getPoints() {
        return points;
    }

    Instant getSettledAt() {
        return settledAt;
    }
}
