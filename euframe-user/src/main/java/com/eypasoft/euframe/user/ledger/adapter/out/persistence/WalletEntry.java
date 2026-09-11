package com.eypasoft.euframe.user.ledger.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

@Getter
@Entity
@Table(schema = "ledger", name = "wallet_entry")
@NoArgsConstructor(access = lombok.AccessLevel.PROTECTED)
public class WalletEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private Long userId;

    @Column(nullable = false, updatable = false, length = 16)
    private String assetType;

    @Column(nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal balanceBefore;

    @Column(nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal balanceAfter;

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

    public static WalletEntry create(
            Long userId,
            String assetType,
            BigDecimal amount,
            BigDecimal balanceBefore,
            BigDecimal balanceAfter,
            String businessType,
            String businessKey,
            Long operatorUserId,
            String description
    ) {
        WalletEntry entry = new WalletEntry();
        entry.userId = userId;
        entry.assetType = assetType;
        entry.amount = amount;
        entry.balanceBefore = balanceBefore;
        entry.balanceAfter = balanceAfter;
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
