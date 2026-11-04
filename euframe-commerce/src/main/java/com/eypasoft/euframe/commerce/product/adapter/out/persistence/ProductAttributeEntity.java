package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * {@code commerce.product_attribute} 的持久化映射。整体替换写入，同 {@link ProductImageEntity}。
 */
@Entity
@Table(name = "product_attribute", schema = "commerce")
public class ProductAttributeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "product_id", nullable = false, updatable = false)
    private Long productId;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "name", nullable = false, length = 40)
    private String name;

    @Column(name = "value", nullable = false, length = 200)
    private String value;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected ProductAttributeEntity() {
    }

    ProductAttributeEntity(Long productId, int sortOrder, String name, String value) {
        this.productId = productId;
        this.sortOrder = sortOrder;
        this.name = name;
        this.value = value;
    }

    public Long getId() {
        return id;
    }

    public Long getProductId() {
        return productId;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public String getName() {
        return name;
    }

    public String getValue() {
        return value;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
