package com.eypasoft.euframe.user.ledger.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Getter
@Setter
@Entity
@Table(schema = "ledger", name = "user_wallet")
public class UserWallet {
    @Id
    @Column(updatable = false)
    private Long userId;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal balance;

    @Column(nullable = false)
    private Long points;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(nullable = false)
    private Instant updatedAt;

    public static UserWallet empty(Long userId) {
        UserWallet wallet = new UserWallet();
        wallet.userId = userId;
        wallet.balance = BigDecimal.ZERO;
        wallet.points = 0L;
        return wallet;
    }

    @PrePersist
    @PreUpdate
    void touch() {
        if (balance == null) balance = BigDecimal.ZERO;
        if (points == null) points = 0L;
        updatedAt = Instant.now();
    }
}
