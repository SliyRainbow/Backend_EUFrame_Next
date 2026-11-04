package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;

/** {@code commerce.product_flash_sale} 的持久化映射。主键就是商品 id：一件商品一个。 */
@Entity
@Table(name = "product_flash_sale", schema = "commerce")
class ProductFlashSaleEntity {

    @Id
    @Column(name = "product_id", nullable = false, updatable = false)
    private Long productId;

    @Column(name = "discount_rate", nullable = false)
    private BigDecimal discountRate;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected ProductFlashSaleEntity() {
        // JPA 要求的无参构造
    }

    ProductFlashSaleEntity(Long productId) {
        this.productId = productId;
    }

    void apply(BigDecimal discountRate, Instant startsAt, Instant endsAt, Instant updatedAt) {
        this.discountRate = discountRate;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.updatedAt = updatedAt;
    }

    Long getProductId() {
        return productId;
    }

    BigDecimal getDiscountRate() {
        return discountRate;
    }

    Instant getStartsAt() {
        return startsAt;
    }

    Instant getEndsAt() {
        return endsAt;
    }
}
