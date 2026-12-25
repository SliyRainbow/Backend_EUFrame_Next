package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import com.eypasoft.euframe.user.accesspass.application.port.out.PassPurchasePersistencePort;
import com.eypasoft.euframe.user.accesspass.domain.PassPurchase;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** 通行证购买记录存储端口的 JPA 实现。只插入、不更新。 */
@Component
class JpaPassPurchaseStorageAdapter implements PassPurchasePersistencePort {

    private final PassPurchaseRepository purchases;

    JpaPassPurchaseStorageAdapter(PassPurchaseRepository purchases) {
        this.purchases = purchases;
    }

    @Override
    public Optional<PassPurchase> findByIdempotencyKey(long userId, String idempotencyKey) {
        return purchases.findByUserIdAndIdempotencyKey(userId, idempotencyKey).map(PassPurchaseEntity::toDomain);
    }

    @Override
    public PassPurchase save(PassPurchase purchase) {
        if (purchase.id() != PassPurchase.UNSAVED_ID) {
            throw new IllegalArgumentException("purchases are insert-only");
        }
        return purchases.save(PassPurchaseEntity.of(purchase)).toDomain();
    }
}
