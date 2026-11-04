package com.eypasoft.euframe.commerce.evaluation.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * {@code commerce.product_evaluation_image} 的持久化映射。只插入、不更新：评价提交后晒图不再变。
 */
@Entity
@Table(name = "product_evaluation_image", schema = "commerce")
class ProductEvaluationImageEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "evaluation_id", nullable = false, updatable = false)
    private Long evaluationId;

    @Column(name = "sort_order", nullable = false, updatable = false)
    private int sortOrder;

    @Column(name = "image_url", nullable = false, length = 500, updatable = false)
    private String imageUrl;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ProductEvaluationImageEntity() {
        // JPA 要求的无参构造
    }

    ProductEvaluationImageEntity(Long evaluationId, int sortOrder, String imageUrl, Instant createdAt) {
        this.evaluationId = evaluationId;
        this.sortOrder = sortOrder;
        this.imageUrl = imageUrl;
        this.createdAt = createdAt;
    }

    Long getEvaluationId() {
        return evaluationId;
    }

    int getSortOrder() {
        return sortOrder;
    }

    String getImageUrl() {
        return imageUrl;
    }
}
