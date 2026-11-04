package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDate;
import java.time.Instant;

@Getter
@Setter
@Entity
@Table(schema = "growth", name = "sign_in_state")
public class UserSignIn {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private Long userId;

    private Integer continueDays; // 当前连续签到天数
    private LocalDate lastSignInDate; // 上次签到日期

    private Instant updatedAt;

    @PrePersist @PreUpdate
    public void prePersist() {
        this.updatedAt = Instant.now();
    }
}
