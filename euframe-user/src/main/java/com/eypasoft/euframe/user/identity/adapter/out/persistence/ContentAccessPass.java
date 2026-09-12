package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 内容分级通行证（V35）。
 *
 * <p>一个用户至多一条未撤销记录，由数据库部分唯一索引
 * {@code uk_content_access_pass_active (user_id) WHERE revoked_at IS NULL} 强制；
 * 应用层的「重复授予改为原行更新」正是为了配合这条约束。
 * 到期（expiresAt 早于当前时间）自动失效但不改行；撤销后该行成为历史。</p>
 */
@Getter
@Setter
@Entity
@Table(schema = "identity", name = "content_access_pass")
public class ContentAccessPass {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(updatable = false)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    /** TEEN / MATURE / ADULT，DB CHECK 同步白名单 */
    @Column(name = "max_rating", nullable = false, length = 16)
    private String maxRating;

    /** LEGACY_VIP / ADMIN_GRANT，DB CHECK 同步白名单 */
    @Column(nullable = false, length = 32)
    private String method;

    @Column(name = "granted_by")
    private Long grantedBy;

    @Column(name = "granted_at", nullable = false)
    private Instant grantedAt;

    /** 空 = 永久 */
    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "revoked_by")
    private Long revokedBy;

    @Column(length = 500)
    private String note;

    @PrePersist
    public void prePersist() {
        if (grantedAt == null) grantedAt = Instant.now();
    }

    public boolean activeAt(Instant now) {
        return revokedAt == null && (expiresAt == null || expiresAt.isAfter(now));
    }
}
