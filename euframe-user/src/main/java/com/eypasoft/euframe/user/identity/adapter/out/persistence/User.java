package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.Instant;

/**
 * Identity account and profile data.
 *
 * Mutable financial, growth and external-login state deliberately lives in
 * ledger.user_wallet, growth.user_growth_account and identity.external_account.
 * Keeping those aggregates out of this entity prevents unrelated profile writes
 * from racing with rewards or balance changes.
 *
 * <p><b>不要改回 {@code @Data}</b>（其余 12 个 JPA 实体同理）。三个理由：</p>
 * <ol>
 *   <li>{@code @Data} 生成的 {@code toString()} 会把**全部字段**打印出来，本实体含
 *       {@code password}（BCrypt 哈希）与 {@code email}。任何一句
 *       {@code log.info("{}", user)} 都会把它们写进日志。</li>
 *   <li>{@code equals}/{@code hashCode} 覆盖包括 {@code @Id} 在内的所有可变字段：
 *       实体在 persist 前后 hashCode 会变，放进 {@code HashSet} 后就再也找不到。</li>
 *   <li>逐字段比较会触发关联的延迟加载，脱离 session 时抛
 *       {@code LazyInitializationException}。</li>
 * </ol>
 * <p>只用 {@code @Getter}/{@code @Setter}，相等性回退到对象标识 —— 这正是 JPA 托管实体
 * 应有的语义。需要值相等时请在 DTO 层做。</p>
 */
@Getter
@Setter
@Entity
@Table(schema = "identity", name = "user_account")
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(updatable = false)
    private Long id;

    @Column(nullable = false, length = 64)
    private String username;

    @Column(name = "username_normalized", insertable = false, updatable = false, nullable = false, length = 64)
    private String usernameNormalized;

    @Column(length = 254)
    private String email;

    @Column(name = "email_normalized", insertable = false, updatable = false, length = 254)
    private String emailNormalized;

    private String phone;

    @Column(nullable = false)
    private String password;

    private String nickname;
    private String avatar;
    private String banner;
    private String bio;
    private String ipLocation;
    private String qqId;
    private LocalDate birthday;
    private String gender;
    private String race;
    private String privacy;
    private String location;

    @Column(nullable = false)
    private String role;

    /** 1 = active, 0 = banned. Kept numeric until the public API status contract is migrated. */
    @Column(nullable = false)
    private Integer status;

    /** Incremented whenever credentials, role or account status changes. */
    @Column(name = "token_version", nullable = false)
    private Long tokenVersion;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private Long version;

    @PrePersist
    public void prePersist() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
        username = normalizeDisplayValue(username);
        email = normalizeEmail(email);
        if (role == null) role = "USER";
        if (status == null) status = 1;
        if (tokenVersion == null) tokenVersion = 0L;
        if (version == null) version = 0L;
        if (ipLocation == null) ipLocation = "未知";
        if (gender == null) gender = "UNKNOWN";
        if (privacy == null) privacy = "PUBLIC";
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = Instant.now();
        username = normalizeDisplayValue(username);
        email = normalizeEmail(email);
    }

    public void bumpTokenVersion() {
        tokenVersion = (tokenVersion == null ? 0L : tokenVersion) + 1L;
    }

    private static String normalizeDisplayValue(String value) {
        return value == null ? null : value.trim();
    }

    private static String normalizeEmail(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim().toLowerCase(java.util.Locale.ROOT);
    }
}
