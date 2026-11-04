package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * {@code commerce.product_sku} 的持久化映射。
 */
@Entity
@Table(name = "product_sku", schema = "commerce")
public class ProductSkuEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "product_id", nullable = false, updatable = false)
    private Long productId;

    @Column(name = "sku_code", length = 64)
    private String skuCode;

    @Column(name = "display_name", nullable = false, length = 80)
    private String displayName;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(name = "price_amount", precision = 19, scale = 2)
    private BigDecimal priceAmount;

    @Column(name = "price_points")
    private Long pricePoints;

    @Column(name = "original_amount", precision = 19, scale = 2)
    private BigDecimal originalAmount;

    /** null 表示不限量（只有早先建的规格会是 null），与列语义一致；不要在这里用 0 代替。 */
    @Column(name = "stock_quantity")
    private Integer stockQuantity;

    @Column(name = "position", nullable = false)
    private Integer position;

    @Column(name = "is_active", nullable = false)
    private Boolean active;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected ProductSkuEntity() {
        // JPA 要求的无参构造
    }

    ProductSkuEntity(Long productId) {
        this.productId = productId;
    }

    Long getId() {
        return id;
    }

    Long getProductId() {
        return productId;
    }

    String getSkuCode() {
        return skuCode;
    }

    void setSkuCode(String skuCode) {
        this.skuCode = skuCode;
    }

    String getDisplayName() {
        return displayName;
    }

    void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    String getImageUrl() {
        return imageUrl;
    }

    void setImageUrl(String imageUrl) {
        this.imageUrl = imageUrl;
    }

    BigDecimal getPriceAmount() {
        return priceAmount;
    }

    void setPriceAmount(BigDecimal priceAmount) {
        this.priceAmount = priceAmount;
    }

    Long getPricePoints() {
        return pricePoints;
    }

    void setPricePoints(Long pricePoints) {
        this.pricePoints = pricePoints;
    }

    BigDecimal getOriginalAmount() {
        return originalAmount;
    }

    void setOriginalAmount(BigDecimal originalAmount) {
        this.originalAmount = originalAmount;
    }

    Integer getStockQuantity() {
        return stockQuantity;
    }

    void setStockQuantity(Integer stockQuantity) {
        this.stockQuantity = stockQuantity;
    }

    Integer getPosition() {
        return position;
    }

    void setPosition(Integer position) {
        this.position = position;
    }

    Boolean getActive() {
        return active;
    }

    void setActive(Boolean active) {
        this.active = active;
    }

    void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
