package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/**
 * {@code commerce.merchant} 的持久化映射。商户主体同时就是对外的店铺。
 */
@Entity
@Table(name = "merchant", schema = "commerce")
class MerchantEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_user_id", nullable = false, updatable = false)
    private Long ownerUserId;

    @Column(name = "display_name", nullable = false, length = 80)
    private String displayName;

    @Column(name = "summary", length = 300)
    private String summary;

    @Column(name = "logo_url", length = 500)
    private String logoUrl;

    @Column(name = "status", nullable = false, length = 24)
    private String status;

    @Column(name = "tier_code", nullable = false, length = 32)
    private String tierCode;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected MerchantEntity() {
        // JPA 要求的无参构造
    }

    MerchantEntity(Long ownerUserId, String displayName, String status, String tierCode,
                   Instant approvedAt, Instant updatedAt) {
        this.ownerUserId = ownerUserId;
        this.displayName = displayName;
        this.status = status;
        this.tierCode = tierCode;
        this.approvedAt = approvedAt;
        this.updatedAt = updatedAt;
    }

    Long getId() {
        return id;
    }

    Long getOwnerUserId() {
        return ownerUserId;
    }

    String getDisplayName() {
        return displayName;
    }

    void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    String getSummary() {
        return summary;
    }

    void setSummary(String summary) {
        this.summary = summary;
    }

    String getLogoUrl() {
        return logoUrl;
    }

    void setLogoUrl(String logoUrl) {
        this.logoUrl = logoUrl;
    }

    String getStatus() {
        return status;
    }

    String getTierCode() {
        return tierCode;
    }

    /** 只由平台处置调用（暂停、恢复、关店），店主改资料不经这里。 */
    void setStatus(String status) {
        this.status = status;
    }

    /** 只由平台处置调用（调整抽成分级）。 */
    void setTierCode(String tierCode) {
        this.tierCode = tierCode;
    }

    void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
