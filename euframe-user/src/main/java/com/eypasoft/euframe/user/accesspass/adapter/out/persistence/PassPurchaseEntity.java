package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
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

    @Column(name = "purchase_no", nullable = false, updatable = false, length = 100)
    private String purchaseNo;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "plan_id", updatable = false)
    private Long planId;

    @Column(name = "plan_name", nullable = false, updatable = false, length = 80)
    private String planName;

    @Enumerated(EnumType.STRING)
    @Column(name = "max_rating", nullable = false, updatable = false, length = 16)
    private PassRating maxRating;

    @Column(name = "duration_days", updatable = false)
    private Integer durationDays;

    @Column(name = "payment_method", nullable = false, updatable = false, length = 16)
    private String paymentMethod;

    @Column(name = "paid_points", updatable = false)
    private Long paidPoints;

    @Column(name = "paid_amount", updatable = false, precision = 19, scale = 2)
    private BigDecimal paidAmount;

    @Column(name = "pass_change", nullable = false, updatable = false, length = 16)
    private String passChange;

    @Column(name = "expiry_known", nullable = false, updatable = false)
    private boolean expiryKnown = true;

    @Column(name = "import_batch_id", updatable = false, length = 80)
    private String importBatchId;

    @Column(name = "expires_at", updatable = false)
    private Instant expiresAt;

    @Column(name = "age_attested", updatable = false)
    private Boolean ageAttested;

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
        entity.planName = purchase.planName();
        entity.maxRating = purchase.rating();
        entity.durationDays = purchase.durationDays();
        entity.paymentMethod = purchase.charge().asset().name();
        entity.paidPoints = purchase.charge().points();
        entity.paidAmount = purchase.charge().amount();
        entity.passChange = purchase.change().name();
        entity.expiresAt = purchase.expiresAt();
        entity.ageAttested = purchase.ageAttested();
        entity.idempotencyKey = purchase.idempotencyKey();
        entity.createdAt = purchase.createdAt();
        return entity;
    }

    PassPurchase toDomain() {
        // This conversion is only used for checkout idempotency. Ordinary purchase queries
        // read a projection from the same table and do not relax the command's invariants.
        if (importBatchId != null || planId == null || ageAttested == null || !expiryKnown) {
            throw new BusinessException(409, "content_pass.idempotency_conflict",
                    "这次请求的标识已用于另一笔购买，请刷新后重试");
        }
        return new PassPurchase(id, purchaseNo, userId, planId, planName, maxRating, durationDays,
                WalletCharge.of(WalletAsset.valueOf(paymentMethod), paidPoints, paidAmount),
                PassChange.valueOf(passChange), expiresAt, ageAttested,
                idempotencyKey, createdAt);
    }
}
