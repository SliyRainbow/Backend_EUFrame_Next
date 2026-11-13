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
 * 身份账号与公开资料的持久化映射。
 *
 * <p>钱包、成长账户和外部登录关系分别持久化，资料更新不参与这些聚合的写入。
 * 本实体仅生成访问器，避免自动生成的日志表示暴露密码或邮箱，以及可变字段参与相等性计算。</p>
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

    /** 账号状态的库内取值，见 AccountStatus：0 封禁、1 正常、2 系统占位。 */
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
