package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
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

    /** Batch lookup of attempts by order IDs and statuses, newest first. */
    List<PaymentAttemptEntity> findByOrderIdInAndStatusInOrderByIdDesc(Collection<Long> orderIds,
                                                                       Collection<String> statuses);

    /** Bulk-closes open attempts for the given orders in a single UPDATE statement. */
    @Modifying
    @Query("""
            UPDATE PaymentAttemptEntity a
            SET a.status = :closedStatus, a.version = a.version + 1
            WHERE a.orderId IN :orderIds AND a.status = :openStatus
            """)
    int closeOpenByOrderIds(@Param("orderIds") Collection<Long> orderIds,
                            @Param("openStatus") String openStatus,
                            @Param("closedStatus") String closedStatus);

    /** Bulk-inserts newly settled per-order share attempts in a single PostgreSQL UNNEST INSERT. */
    @Modifying
    @Query(value = """
            INSERT INTO commerce.payment_attempt
                (pay_no, order_id, channel, amount, status, channel_trade_no, raw_notify, notify_count, paid_at, version)
            SELECT u.pay_no, u.order_id, :channel, u.amount, :status, :channelTradeNo,
                   CAST(NULLIF(:rawNotify, '') AS jsonb), :notifyCount, :paidAt, 0
            FROM UNNEST(
                CAST(:payNos AS varchar[]),
                CAST(:orderIds AS bigint[]),
                CAST(:amounts AS numeric[])
            ) AS u(pay_no, order_id, amount)
            """, nativeQuery = true)
    int insertBatchSettled(@Param("payNos") String[] payNos,
                           @Param("orderIds") Long[] orderIds,
                           @Param("amounts") BigDecimal[] amounts,
                           @Param("channel") String channel,
                           @Param("status") String status,
                           @Param("channelTradeNo") String channelTradeNo,
                           @Param("rawNotify") String rawNotifyJson,
                           @Param("notifyCount") int notifyCount,
                           @Param("paidAt") Instant paidAt);

    /** 走 {@code idx_payment_attempt_order (order_id, id)}。 */
    List<PaymentAttemptEntity> findByOrderIdOrderByIdDesc(Long orderId);

    /** 走 {@code idx_payment_attempt_status_created (status, created_at, id)}。 */
    Page<PaymentAttemptEntity> findByStatusOrderByCreatedAtAscIdAsc(String status, Pageable pageable);
}
