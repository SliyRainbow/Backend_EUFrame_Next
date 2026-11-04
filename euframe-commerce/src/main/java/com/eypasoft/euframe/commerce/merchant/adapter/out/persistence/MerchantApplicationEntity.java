package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code commerce.merchant_application} 的持久化映射。
 *
 * <p>只在适配器层出现，绝不外泄到应用层或契约模块——聚合与它之间靠
 * {@link JpaMerchantApplicationStorageAdapter} 显式互转，避免把 JPA 生命周期
 * 混进领域不变量里。</p>
 *
 * <p>{@code extraFields} 用 Hibernate 原生的 {@link SqlTypes#JSON} 映射到 jsonb，
 * 不写自定义 AttributeConverter：转换器只能映射到字符串列，绑到 jsonb 会被
 * PostgreSQL 以类型不符拒绝，除非在 JDBC 连接上全局放宽 stringtype——
 * 为一个字段牺牲全局类型安全并不划算。</p>
 */
@Entity
@Table(name = "merchant_application", schema = "commerce")
public class MerchantApplicationEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "applicant_user_id", nullable = false, updatable = false)
    private Long applicantUserId;

    @Column(name = "shop_name", nullable = false, length = 80)
    private String shopName;

    @Column(name = "intended_products", nullable = false, length = 1000)
    private String intendedProducts;

    @Column(name = "form_version", nullable = false)
    private Integer formVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extra_fields", nullable = false)
    private Map<String, Object> extraFields = new LinkedHashMap<>();

    @Column(name = "status", nullable = false, length = 24)
    private String status;

    @Column(name = "reviewer_user_id")
    private Long reviewerUserId;

    @Column(name = "review_note", length = 500)
    private String reviewNote;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "merchant_id")
    private Long merchantId;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** 与 {@code version} 列配合做乐观锁：审核台两人同时处理同一条申请时，后提交的会失败而不是静默覆盖。 */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected MerchantApplicationEntity() {
        // JPA 要求的无参构造
    }

    MerchantApplicationEntity(Long applicantUserId, String shopName, String intendedProducts,
                             Integer formVersion, Map<String, Object> extraFields, String status) {
        this.applicantUserId = applicantUserId;
        this.shopName = shopName;
        this.intendedProducts = intendedProducts;
        this.formVersion = formVersion;
        this.extraFields = extraFields == null ? new LinkedHashMap<>() : new LinkedHashMap<>(extraFields);
        this.status = status;
    }

    Long getId() {
        return id;
    }

    Long getApplicantUserId() {
        return applicantUserId;
    }

    String getShopName() {
        return shopName;
    }

    void setShopName(String shopName) {
        this.shopName = shopName;
    }

    String getIntendedProducts() {
        return intendedProducts;
    }

    void setIntendedProducts(String intendedProducts) {
        this.intendedProducts = intendedProducts;
    }

    Integer getFormVersion() {
        return formVersion;
    }

    Map<String, Object> getExtraFields() {
        return extraFields;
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

    Long getMerchantId() {
        return merchantId;
    }

    void setMerchantId(Long merchantId) {
        this.merchantId = merchantId;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
