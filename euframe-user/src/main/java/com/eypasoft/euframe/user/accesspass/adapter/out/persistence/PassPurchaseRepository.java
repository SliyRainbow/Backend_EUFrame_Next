package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface PassPurchaseRepository extends JpaRepository<PassPurchaseEntity, Long> {

    /** 走唯一约束 uk_content_access_pass_purchase_idempotency (user_id, idempotency_key)。 */
    Optional<PassPurchaseEntity> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);
}
