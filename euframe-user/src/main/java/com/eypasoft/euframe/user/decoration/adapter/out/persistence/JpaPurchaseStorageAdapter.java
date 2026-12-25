package com.eypasoft.euframe.user.decoration.adapter.out.persistence;

import com.eypasoft.euframe.user.decoration.application.port.out.PurchasePersistencePort;
import com.eypasoft.euframe.user.decoration.domain.Purchase;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** 购买记录存储端口的 JPA 实现。只插入、不更新。 */
@Component
class JpaPurchaseStorageAdapter implements PurchasePersistencePort {

    private final PurchaseRepository purchases;

    JpaPurchaseStorageAdapter(PurchaseRepository purchases) {
        this.purchases = purchases;
    }

    @Override
    public Optional<Purchase> findByIdempotencyKey(long userId, String idempotencyKey) {
        return purchases.findByUserIdAndIdempotencyKey(userId, idempotencyKey).map(PurchaseEntity::toDomain);
    }

    @Override
    public Purchase save(Purchase purchase) {
        if (purchase.id() != Purchase.UNSAVED_ID) {
            throw new IllegalArgumentException("purchases are insert-only");
        }
        return purchases.save(PurchaseEntity.of(purchase)).toDomain();
    }
}
