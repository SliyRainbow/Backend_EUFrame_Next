package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/**
 * {@code commerce.product} 的持久化映射。
 *
 * <p>只在适配器层出现，绝不外泄到应用层或契约模块——聚合与它之间靠
 * {@link JpaProductStorageAdapter} 显式互转。</p>
 *
 * <p>规格<strong>不</strong>用 {@code @OneToMany} 关联：全仓没有一处 JPA 关联映射，
 * 一律是扁平实体 + 适配器显式组装。这里跟随该惯例，SKU 的增删改在适配器里显式 diff，
 * 换来的是"聚合怎么落库"完全可读、可测，而不是散落在级联与 orphanRemoval 的语义里。</p>
 */
@Entity
@Table(name = "product", schema = "commerce")
public class ProductEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "merchant_id", nullable = false, updatable = false)
    private Long merchantId;

    @Column(name = "category_id")
    private Long categoryId;

    @Column(name = "title", nullable = false, length = 120)
    private String title;

    @Column(name = "subtitle", length = 200)
    private String subtitle;

    @Column(name = "description")
    private String description;

    @Column(name = "cover_url", length = 500)
    private String coverUrl;

    @Column(name = "video_url", length = 500)
    private String videoUrl;

    @Column(name = "status", nullable = false, length = 24)
    private String status;

    @Column(name = "reviewer_user_id")
    private Long reviewerUserId;

    @Column(name = "review_note", length = 500)
    private String reviewNote;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "listed_at")
    private Instant listedAt;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** 与 {@code version} 列配合做乐观锁：商户与管理员同时处置同一件商品时，后提交的会失败而不是静默覆盖。 */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected ProductEntity() {
        // JPA 要求的无参构造
    }

    ProductEntity(Long merchantId, String status) {
        this.merchantId = merchantId;
        this.status = status;
    }

    Long getId() {
        return id;
    }

    Long getMerchantId() {
        return merchantId;
    }

    Long getCategoryId() {
        return categoryId;
    }

    void setCategoryId(Long categoryId) {
        this.categoryId = categoryId;
    }

    String getTitle() {
        return title;
    }

    void setTitle(String title) {
        this.title = title;
    }

    String getSubtitle() {
        return subtitle;
    }

    void setSubtitle(String subtitle) {
        this.subtitle = subtitle;
    }

    String getDescription() {
        return description;
    }

    void setDescription(String description) {
        this.description = description;
    }

    String getCoverUrl() {
        return coverUrl;
    }

    void setCoverUrl(String coverUrl) {
        this.coverUrl = coverUrl;
    }

    String getVideoUrl() {
        return videoUrl;
    }

    void setVideoUrl(String videoUrl) {
        this.videoUrl = videoUrl;
    }

    String getStatus() {
        return status;
    }

    void setStatus(String status) {
        this.status = status;
    }

    Long getReviewerUserId() {
        return reviewerUserId;
    }

    void setReviewerUserId(Long reviewerUserId) {
        this.reviewerUserId = reviewerUserId;
    }

    String getReviewNote() {
        return reviewNote;
    }

    void setReviewNote(String reviewNote) {
        this.reviewNote = reviewNote;
    }

    Instant getReviewedAt() {
        return reviewedAt;
    }

    void setReviewedAt(Instant reviewedAt) {
        this.reviewedAt = reviewedAt;
    }

    Instant getListedAt() {
        return listedAt;
    }

    void setListedAt(Instant listedAt) {
        this.listedAt = listedAt;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
