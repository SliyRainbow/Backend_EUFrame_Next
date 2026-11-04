package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import com.eypasoft.euframe.user.accesspass.domain.PassChange;
import com.eypasoft.euframe.user.accesspass.domain.PassPurchase;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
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

/** {@code identity.content_access_pass_purchase} 的持久化映射。对账凭证：每一列都只在插入时写。 */
@Entity
@Table(name = "content_access_pass_purchase", schema = "identity")
class PassPurchaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "purchase_no", nullable = false, updatable = false, length = 32)
    private String purchaseNo;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "plan_id", nullable = false, updatable = false)
    private Long planId;

    @Enumerated(EnumType.STRING)
    @Column(name = "max_rating", nullable = false, updatable = false, length = 16)
    private PassRating maxRating;

    @Column(name = "duration_days", updatable = false)
    private Integer durationDays;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", nullable = false, updatable = false, length = 16)
    private WalletAsset paymentMethod;

    @Column(name = "paid_points", updatable = false)
    private Long paidPoints;

    @Column(name = "paid_amount", updatable = false, precision = 19, scale = 2)
    private BigDecimal paidAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "pass_change", nullable = false, updatable = false, length = 16)
    private PassChange passChange;

    @Column(name = "expires_at", updatable = false)
    private Instant expiresAt;

    @Column(name = "age_attested", nullable = false, updatable = false)
    private boolean ageAttested;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 80)
    private String idempotencyKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PassPurchaseEntity() {
        // JPA 要求的无参构造
    }

    static PassPurchaseEntity of(PassPurchase purchase) {
        PassPurchaseEntity entity = new PassPurchaseEntity();
        entity.purchaseNo = purchase.purchaseNo();
        entity.userId = purchase.userId();
        entity.planId = purchase.planId();
        entity.maxRating = purchase.rating();
        entity.durationDays = purchase.durationDays();
        entity.paymentMethod = purchase.charge().asset();
        entity.paidPoints = purchase.charge().points();
        entity.paidAmount = purchase.charge().amount();
        entity.passChange = purchase.change();
        entity.expiresAt = purchase.expiresAt();
        entity.ageAttested = purchase.ageAttested();
        entity.idempotencyKey = purchase.idempotencyKey();
        entity.createdAt = purchase.createdAt();
        return entity;
    }

    PassPurchase toDomain() {
        return new PassPurchase(id, purchaseNo, userId, planId, maxRating, durationDays,
                WalletCharge.of(paymentMethod, paidPoints, paidAmount), passChange, expiresAt, ageAttested,
                idempotencyKey, createdAt);
    }
}
