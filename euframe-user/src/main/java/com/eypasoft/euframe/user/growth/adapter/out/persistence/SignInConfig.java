package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(schema = "growth", name = "sign_in_config")
public class SignInConfig {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Integer dayNumber; // 第几天 (1, 2, ... 7)

    private Integer rewardPoints; // 积分奖励
    private Integer rewardExp;    // 经验奖励

    @Column(columnDefinition = "TEXT")
    private String extraReward;   // 额外奖励 (JSON, 如勋章)

    /** 奖励预览中的周期结束标记；连续天数由签到用例维护，周期长度由最大 dayNumber 决定。 */
    private Boolean isCycleEnd = false;
}
