package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.Instant;

/**
 * 签到流水。
 *
 * 设计说明：
 * - 每成功签到一次写入一行；与 {@link UserSignIn}（仅维护连续天数 + 最后签到日期）解耦，
 *   保证日历需要的"哪几天签到了"是一等数据。
 * - rewardPoints / rewardExp 是签到当时实际发放的奖励快照，
 *   与 {@link SignInConfig}（管理员可编辑）解耦，避免"管理员调整奖励配额后历史签到记录被改写"。
 */
@Getter
@Setter
@Entity
@Table(
        schema = "growth",
        name = "sign_in_record",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_signin_user_date",
                columnNames = {"user_id", "sign_in_date"}
        ),
        indexes = {
                @Index(name = "idx_signin_user_date", columnList = "user_id, sign_in_date")
        }
)
public class UserSignInRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "sign_in_date", nullable = false)
    private LocalDate signInDate;

    /** 签到落在循环中的第几天（1..maxConfigDay），便于前端按循环高亮奖励 */
    @Column(name = "cycle_day")
    private Integer cycleDay;

    /** 当时连续签到天数的快照 */
    @Column(name = "continue_days")
    private Integer continueDays;

    /** 实际发放的积分（快照） */
    @Column(name = "reward_points")
    private Integer rewardPoints;

    /** 实际发放的经验（快照） */
    @Column(name = "reward_exp")
    private Integer rewardExp;

    @Column(name = "created_at")
    private Instant createdAt;

    @PrePersist
    public void prePersist() {
        this.createdAt = Instant.now();
    }
}
