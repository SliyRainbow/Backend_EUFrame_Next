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
@Table(schema = "growth", name = "experience_entry")
@NoArgsConstructor(access = lombok.AccessLevel.PROTECTED)
public class ExperienceEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, updatable = false)
    private Long userId;
    @Column(updatable = false, length = 64)
    private String taskCode;
    @Column(nullable = false, updatable = false)
    private Long amount;
    @Column(nullable = false, updatable = false)
    private Long experienceAfter;
    @Column(nullable = false, updatable = false, length = 64)
    private String businessType;
    @Column(nullable = false, updatable = false, length = 160)
    private String businessKey;
    @Column(updatable = false)
    private Long operatorUserId;
    @Column(updatable = false, length = 500)
    private String description;
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    public static ExperienceEntry create(Long userId, String taskCode, long amount, long experienceAfter,
                                         String businessType, String businessKey, Long operatorUserId,
                                         String description) {
        ExperienceEntry entry = new ExperienceEntry();
        entry.userId = userId;
        entry.taskCode = taskCode;
        entry.amount = amount;
        entry.experienceAfter = experienceAfter;
        entry.businessType = businessType;
        entry.businessKey = businessKey;
        entry.operatorUserId = operatorUserId;
        entry.description = description;
        return entry;
    }

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = Instant.now();
    }
}
