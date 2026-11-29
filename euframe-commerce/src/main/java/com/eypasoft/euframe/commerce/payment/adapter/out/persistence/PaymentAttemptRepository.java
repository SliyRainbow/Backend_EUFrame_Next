package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Spring Data 仓储。只被同包的适配器调用。 */
interface PaymentAttemptRepository extends JpaRepository<PaymentAttemptEntity, Long> {

    @Modifying
    @Query(value = """
            INSERT INTO commerce.additional_payment_receipt(payment_attempt_id, channel_trade_no)
            VALUES (:attemptId, :tradeNo) ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertAdditionalReceipt(long attemptId, String tradeNo);

    Optional<PaymentAttemptEntity> findByPayNo(String payNo);

    /** 订单处于这些状态的尝试，新的在前。走 {@code idx_payment_attempt_order (order_id, id)}。 */
    List<PaymentAttemptEntity> findByOrderIdAndStatusInOrderByIdDesc(Long orderId, Collection<String> statuses,
                                                                      Limit limit);

    /** 走 {@code idx_payment_attempt_order (order_id, id)}。 */
    List<PaymentAttemptEntity> findByOrderIdOrderByIdDesc(Long orderId);

    /** 走 {@code idx_payment_attempt_status_created (status, created_at, id)}。 */
    Page<PaymentAttemptEntity> findByStatusOrderByCreatedAtAscIdAsc(String status, Pageable pageable);
}
