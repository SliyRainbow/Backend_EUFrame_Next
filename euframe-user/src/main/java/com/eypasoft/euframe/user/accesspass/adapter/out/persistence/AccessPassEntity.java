package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import com.eypasoft.euframe.user.accesspass.domain.AccessPass;
import com.eypasoft.euframe.user.accesspass.domain.PassMethod;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * {@code identity.content_access_pass}（V35）的持久化映射。
 *
 * <p>一个用户至多一条未撤销记录，由部分唯一索引 {@code uk_content_access_pass_active} 强制；
 * 重新授予、购买续期都改原行。到期不改行；撤销后那一行成为历史。</p>
 */
@Entity
@Table(name = "content_access_pass", schema = "identity")
class AccessPassEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "max_rating", nullable = false, length = 16)
    private PassRating maxRating;

    @Enumerated(EnumType.STRING)
    @Column(name = "method", nullable = false, length = 32)
    private PassMethod method;

    @Column(name = "granted_by")
    private Long grantedBy;

    @Column(name = "granted_at", nullable = false)
    private Instant grantedAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "revoked_by")
    private Long revokedBy;

    @Column(name = "note", length = 500)
    private String note;

    protected AccessPassEntity() {
        // JPA 要求的无参构造
    }

    AccessPassEntity(long userId) {
        this.userId = userId;
    }

    void apply(AccessPass pass) {
        this.maxRating = pass.rating();
        this.method = pass.method();
        this.grantedBy = pass.grantedBy();
        this.grantedAt = pass.grantedAt();
        this.expiresAt = pass.expiresAt();
        this.note = pass.note();
    }

    void revoke(long operatorId, Instant now) {
        this.revokedAt = now;
        this.revokedBy = operatorId;
    }

    AccessPass toDomain() {
        return new AccessPass(id, userId, maxRating, method, grantedBy, grantedAt, expiresAt, note);
    }
}
