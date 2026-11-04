package com.eypasoft.euframe.user.decoration.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface PurchaseRepository extends JpaRepository<PurchaseEntity, Long> {

    /** 走唯一约束 uk_purchase_idempotency (user_id, idempotency_key)。 */
    Optional<PurchaseEntity> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);

    /** 走 idx_purchase_item。 */
    boolean existsByItemId(Long itemId);
}
