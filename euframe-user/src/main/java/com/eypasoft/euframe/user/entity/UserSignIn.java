package com.eypasoft.euframe.user.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "tb_user_signin")
public class UserSignIn {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private Long userId;

    private Integer continueDays; // 当前连续签到天数
    private LocalDate lastSignInDate; // 上次签到日期

    private LocalDateTime updatedAt;

    @PrePersist @PreUpdate
    public void prePersist() {
        this.updatedAt = LocalDateTime.now();
    }
}