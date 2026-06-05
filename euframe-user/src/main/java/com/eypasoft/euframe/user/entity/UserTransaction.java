package com.eypasoft.euframe.user.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "tb_user_transaction")
public class UserTransaction {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long userId;

    // TYPE: BALANCE (余额), POINTS (积分)
    private String type;

    // 操作金额/数值 (正数为入账，负数为出账)
    private BigDecimal amount;

    // 变动说明
    private String description;

    private LocalDateTime createTime;

    @PrePersist
    public void prePersist() {
        this.createTime = LocalDateTime.now();
    }
}