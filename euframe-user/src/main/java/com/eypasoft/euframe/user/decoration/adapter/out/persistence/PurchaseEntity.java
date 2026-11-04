package com.eypasoft.euframe.user.decoration.adapter.out.persistence;

import com.eypasoft.euframe.user.decoration.domain.Purchase;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import com.eypasoft.euframe.user.ledger.domain.WalletCharge;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

/** {@code decoration.purchase} 的持久化映射。对账凭证：每一列都只在插入时写。 */
@Entity
@Table(name = "purchase", schema = "decoration")
class PurchaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "purchase_no", nullable = false, updatable = false, length = 32)
    private String purchaseNo;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "item_id", nullable = false, updatable = false)
    private Long itemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", nullable = false, updatable = false, length = 16)
    private WalletAsset paymentMethod;

    @Column(name = "paid_points", updatable = false)
    private Long paidPoints;

    @Column(name = "paid_amount", updatable = false, precision = 19, scale = 2)
    private BigDecimal paidAmount;

    @Column(name = "duration_days", updatable = false)
    private Integer durationDays;

    @Column(name = "expires_at", updatable = false)
    private Instant expiresAt;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 80)
    private String idempotencyKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PurchaseEntity() {
        // JPA 要求的无参构造
    }

    static PurchaseEntity of(Purchase purchase) {
        PurchaseEntity entity = new PurchaseEntity();
        entity.purchaseNo = purchase.purchaseNo();
        entity.userId = purchase.userId();
        entity.itemId = purchase.itemId();
        entity.paymentMethod = purchase.charge().asset();
        entity.paidPoints = purchase.charge().points();
        entity.paidAmount = purchase.charge().amount();
        entity.durationDays = purchase.durationDays();
        entity.expiresAt = purchase.expiresAt();
        entity.idempotencyKey = purchase.idempotencyKey();
        entity.createdAt = purchase.createdAt();
        return entity;
    }

    Purchase toDomain() {
        return new Purchase(id, purchaseNo, userId, itemId, WalletCharge.of(paymentMethod, paidPoints, paidAmount),
                durationDays, expiresAt, idempotencyKey, createdAt);
    }
}
