package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Getter
@Entity
@Table(schema = "growth", name = "reward_fact")
@NoArgsConstructor(access = lombok.AccessLevel.PROTECTED)
public class RewardFact {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, updatable = false)
    private Long userId;
    @Column(nullable = false, updatable = false, length = 64)
    private String businessType;
    @Column(nullable = false, updatable = false, length = 160)
    private String businessKey;
    @Column(updatable = false, length = 64)
    private String taskCode;
    @Column(nullable = false, updatable = false)
    private Long experienceAmount;
    @Column(nullable = false, updatable = false)
    private Long pointsAmount;
    @Column(updatable = false)
    private Long operatorUserId;
    @Column(updatable = false, length = 500)
    private String description;
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    public static RewardFact create(Long userId, String businessType, String businessKey, String taskCode,
                                    long experienceAmount, long pointsAmount, Long operatorUserId,
                                    String description) {
        RewardFact fact = new RewardFact();
        fact.userId = userId;
        fact.businessType = businessType;
        fact.businessKey = businessKey;
        fact.taskCode = taskCode;
        fact.experienceAmount = experienceAmount;
        fact.pointsAmount = pointsAmount;
        fact.operatorUserId = operatorUserId;
        fact.description = description;
        return fact;
    }

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = Instant.now();
    }
}
