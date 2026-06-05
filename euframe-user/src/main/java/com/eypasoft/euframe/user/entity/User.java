package com.eypasoft.euframe.user.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "tb_user")
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true)
    private String username;

    @Column(unique = true)
    private String email;

    private String phone;
    private String password;
    private String nickname;
    private String avatar;
    private String banner;

    // --- 个人信息 ---
    private String bio;
    private String ipLocation;
    private String qqId;

    // --- 资料卡新增字段 ---
    private LocalDate birthday;
    private String gender;   // MALE / FEMALE / SECRET
    private String race;     // 自定义种族标签，例如：独角兽
    private String privacy;  // PUBLIC / FRIENDS / PRIVATE
    private String location; // 用户自填属地，区别于 ipLocation

    // --- 资产信息 ---
    private BigDecimal balance; // 余额
    private Integer points; // 积分

    // --- 【新增】成长体系字段 ---
    @Column(columnDefinition = "int default 1")
    private Integer level; // 当前等级 (默认为1)

    @Column(columnDefinition = "int default 0")
    private Integer experience; // 当前经验值 (累计总值)
    // -------------------------

    // 第三方登录
    private String qqOpenid;
    private String wxOpenid;

    private String role; // USER, ADMIN
    private Integer status; // 1:正常

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    /**
     * JPA 乐观锁版本号。
     *
     * 高并发场景（成长奖励、未来支付扣款）下原本的"读-改-写"流程会丢更新：
     * A 和 B 同时读到 balance=100，A 减 30 写回 70，B 减 50 写回 50（A 的扣款消失了）。
     * 加 @Version 后 JPA 会在 update 时把 WHERE version=? 加进去并把版本号 +1，
     * 后写者发现行没被更新就抛 ObjectOptimisticLockingFailureException，由调用方重试。
     *
     * 旧数据该字段为 null —— @Version + 默认值 0 在 PostgreSQL 里需要表已有列；
     * 部署时记得 ALTER TABLE tb_user ADD COLUMN version BIGINT DEFAULT 0；。
     */
    @Version
    @Column(columnDefinition = "bigint default 0")
    private Long version;

    @PrePersist
    public void prePersist() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
        if (this.role == null) this.role = "USER";
        if (this.status == null) this.status = 1;
        if (this.balance == null) this.balance = BigDecimal.ZERO;
        if (this.points == null) this.points = 0;
        if (this.ipLocation == null) this.ipLocation = "未知";

        // 资料卡默认值
        if (this.gender == null) this.gender = "SECRET";
        if (this.privacy == null) this.privacy = "PUBLIC";

        // 初始化等级数据
        if (this.level == null) this.level = 1;
        if (this.experience == null) this.experience = 0;
    }

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
