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

    // 是否为周期的最后一天。
    // true: 签完这天后，用户连续天数重置逻辑触发 (或循环回第1天)
    private Boolean isCycleEnd = false;
}
