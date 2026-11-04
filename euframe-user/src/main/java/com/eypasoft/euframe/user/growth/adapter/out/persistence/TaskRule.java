package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;

/**
 * 任务规则实体类
 * 针对 PostgreSQL 语法进行 DDL 优化
 */
@Getter
@Setter
@Entity
@Table(schema = "growth", name = "task_rule")
public class TaskRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private String taskCode; // 任务标识 (如: PUBLISH_POST)

    private String name;

    private String description;

    @Column(nullable = false)
    @ColumnDefault("0")
    private Integer expReward = 0;    // 经验奖励

    @Column(nullable = false)
    @ColumnDefault("0")
    private Integer pointsReward = 0; // 积分奖励

    @Column(nullable = false)
    @ColumnDefault("0")
    private Integer dailyLimit = 0;   // 每日上限 (0=不限)

    @Column(length = 20, nullable = false)
    @ColumnDefault("'DAILY'")         // 注意：单引号用于标识数据库字符串内容
    private String type = "DAILY";    // DAILY (每日), ONCE (一次性)

    @Column(nullable = false)
    @ColumnDefault("true")
    private Boolean isActive = true;
}
