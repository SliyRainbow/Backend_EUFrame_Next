package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * {@code commerce.product_image} 的持久化映射。
 *
 * <p>没有 {@code version} 列：图册是整体替换写入的（见适配器 {@code replaceImages}），
 * 不存在「两个人分别改同一行」的场景，乐观锁在这里只是多一列。</p>
 */
@Entity
@Table(name = "product_image", schema = "commerce")
public class ProductImageEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "product_id", nullable = false, updatable = false)
    private Long productId;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "image_url", nullable = false, length = 500)
    private String imageUrl;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected ProductImageEntity() {
    }

    ProductImageEntity(Long productId, int sortOrder, String imageUrl) {
        this.productId = productId;
        this.sortOrder = sortOrder;
        this.imageUrl = imageUrl;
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

    public String getImageUrl() {
        return imageUrl;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
