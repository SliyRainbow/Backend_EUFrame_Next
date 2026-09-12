package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@Entity
@Table(schema = "growth", name = "user_growth_account")
public class UserGrowthAccount {
    @Id
    @Column(updatable = false)
    private Long userId;

    @Column(nullable = false)
    private Integer level;

    @Column(nullable = false)
    private Long experience;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(nullable = false)
    private Instant updatedAt;

    public static UserGrowthAccount empty(Long userId) {
        UserGrowthAccount account = new UserGrowthAccount();
        account.userId = userId;
        account.level = 1;
        account.experience = 0L;
        return account;
    }

    @PrePersist
    @PreUpdate
    void touch() {
        if (level == null) level = 1;
        if (experience == null) experience = 0L;
        updatedAt = Instant.now();
    }
}
