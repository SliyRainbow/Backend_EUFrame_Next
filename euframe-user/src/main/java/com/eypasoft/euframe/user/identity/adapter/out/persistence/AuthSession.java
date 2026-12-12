package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.user.identity.domain.SessionChannel;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * 刷新令牌会话注册表（V41）。
 *
 * <p>每次登录开一个 family；refresh 轮换一次并经 {@code replacedById} 指向后继；
 * 旧令牌再次出现视为盗用信号，撤销整个 family；logout 撤销 family。
 * 存储形态是 {@code refreshSelector}（明文查询键）+ {@code refreshVerifierHash}
 * （SHA-256），数据库整表泄露也无法重放刷新请求。</p>
 */
@Getter
@Setter
@Entity
@Table(schema = "identity", name = "auth_session")
public class AuthSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(updatable = false)
    private Long id;

    /** 会话归属用户（无关联实体：审计/管理端不需要经实体图访问）。 */
    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    /** 同一次登录派生的令牌链共享 family；family 撤销按 (userId, familyId) 扫描。 */
    @Column(name = "family_id", nullable = false, updatable = false)
    private Long familyId;

    /** OAuth 2.0 授权会话绑定的应用标识；Web Cookie 会话与个人访问令牌会话为空。 */
    @Column(name = "application_id", updatable = false)
    private UUID applicationId;

    /** 刷新令牌查询键，43 字符 base64url；客户端持有「selector.verifier」。 */
    @Column(name = "refresh_selector", nullable = false, updatable = false, length = 43)
    private String refreshSelector;

    @Enumerated(EnumType.STRING)
    @Column(name = "client_channel", nullable = false, updatable = false, length = 16)
    private SessionChannel clientChannel = SessionChannel.WEB;

    /** SHA-256(verifier) 十六进制；不存明文 verifier。 */
    @Column(name = "refresh_verifier_hash", nullable = false, updatable = false, length = 64)
    private String refreshVerifierHash;

    /** 签发时用户的 token_version 快照；改密/封禁 bump 后旧会话的刷新立即失效。 */
    @Column(name = "token_version", nullable = false, updatable = false)
    private Long tokenVersion;

    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    /** 轮换时间；非空即本令牌已被替换，再次出现是盗用信号。 */
    @Column(name = "rotated_at")
    private Instant rotatedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    /** 轮换后的后继会话行；CHECK 约束要求与 rotatedAt 同时非空。 */
    @Column(name = "replaced_by_id")
    private Long replacedById;

    @PrePersist
    public void prePersist() {
        if (issuedAt == null) issuedAt = Instant.now();
    }

    public boolean isOpenAt(Instant now) {
        return revokedAt == null && rotatedAt == null && expiresAt.isAfter(now);
    }
}
