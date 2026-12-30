package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Spring Data 仓储。仅供同包适配器使用。
 *
 * <p>「从没发起过退款的未入账现金」按实体名引用支付尝试实体：走支付尝试的
 * {@code idx_payment_attempt_status_created} 与退款的 {@code idx_refund_payment_attempt}。</p>
 */
interface RefundRepository extends JpaRepository<RefundEntity, Long> {

    /** 走 {@code idx_refund_order (order_id, id)}。 */
    List<RefundEntity> findByOrderIdOrderByIdDesc(Long orderId);

    /** 走 {@code idx_refund_after_sale (after_sale_id, id)}。 */
    List<RefundEntity> findByAfterSaleIdOrderByIdDesc(Long afterSaleId);

    /** 至多一行（{@code uk_refund_attempt_live}）。 */
    Optional<RefundEntity> findFirstByPaymentAttemptIdAndStatusNot(Long paymentAttemptId, String status);

    /** 走 {@code idx_refund_status (status, id)}。 */
    Page<RefundEntity> findByStatusOrderByIdAsc(String status, Pageable pageable);

    /** 走 {@code idx_refund_status (status, id)} 索引计数。 */
    long countByStatus(String status);

    List<RefundEntity> findByStatusAndCreatedAtBeforeOrderByIdAsc(String status, Instant before, Limit limit);

    @Query("SELECT a.id FROM PaymentAttemptEntity a WHERE a.status = 'UNAPPLIED'"
            + " AND NOT EXISTS (SELECT 1 FROM RefundEntity r WHERE r.paymentAttemptId = a.id)"
            + " ORDER BY a.createdAt ASC, a.id ASC")
    List<Long> findUnappliedPaymentsNeverRefunded(Limit limit);
}
