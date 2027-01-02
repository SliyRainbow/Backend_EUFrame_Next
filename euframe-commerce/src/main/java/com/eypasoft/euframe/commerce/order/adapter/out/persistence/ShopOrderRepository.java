package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Spring Data 仓储。只被同包的适配器调用。 */
interface ShopOrderRepository extends JpaRepository<ShopOrderEntity, Long> {

    @Modifying
    @Query(value = """
            INSERT INTO commerce.checkout_receipt(buyer_id, request_key, request_hash) VALUES (:buyer, :key, :hash)
            ON CONFLICT (buyer_id, request_key) DO NOTHING
            """, nativeQuery = true)
    int reserveCheckout(@Param("buyer") long buyer, @Param("key") String key, @Param("hash") String hash);

    @Query(value = """
            SELECT EXISTS(SELECT 1 FROM commerce.checkout_receipt WHERE buyer_id = :buyer AND request_key = :key
                          AND (request_hash IS NULL OR request_hash = :hash))
            """, nativeQuery = true)
    boolean matchesCheckout(@Param("buyer") long buyer, @Param("key") String key, @Param("hash") String hash);

    /**
     * 批量插入新订单并按输入顺序返回数据库生成的主键列表（{@code UNNEST ... WITH ORDINALITY ORDER BY ord RETURNING id}）。
     */
    @Transactional
    @Query(value = """
            INSERT INTO commerce.shop_order (
                order_no, buyer_user_id, merchant_id, status,
                total_amount, total_points,
                shipping_amount, shipping_points, discount_amount,
                idempotency_key, payment_method, paid_at,
                cancelled_at, cancel_reason, settled_at,
                settlement_mode, created_at, updated_at, version
            )
            SELECT u.order_no, u.buyer_user_id, u.merchant_id, u.status,
                   u.total_amount, u.total_points,
                   u.shipping_amount, u.shipping_points, u.discount_amount,
                   u.idempotency_key, u.payment_method, u.paid_at,
                   u.cancelled_at, u.cancel_reason, u.settled_at,
                   u.settlement_mode, u.created_at, :updatedAt, 0
            FROM UNNEST(
                CAST(:orderNos AS varchar[]),
                CAST(:buyerUserIds AS bigint[]),
                CAST(:merchantIds AS bigint[]),
                CAST(:statuses AS varchar[]),
                CAST(:totalAmounts AS numeric[]),
                CAST(:totalPoints AS bigint[]),
                CAST(:shippingAmounts AS numeric[]),
                CAST(:shippingPoints AS bigint[]),
                CAST(:discountAmounts AS numeric[]),
                CAST(:idempotencyKeys AS varchar[]),
                CAST(:paymentMethods AS varchar[]),
                CAST(:paidAts AS timestamptz[]),
                CAST(:cancelledAts AS timestamptz[]),
                CAST(:cancelReasons AS varchar[]),
                CAST(:settledAts AS timestamptz[]),
                CAST(:settlementModes AS varchar[]),
                CAST(:createdAts AS timestamptz[])
            ) WITH ORDINALITY AS u(
                order_no, buyer_user_id, merchant_id, status,
                total_amount, total_points,
                shipping_amount, shipping_points, discount_amount,
                idempotency_key, payment_method, paid_at,
                cancelled_at, cancel_reason, settled_at,
                settlement_mode, created_at, ord
            )
            ORDER BY u.ord
            RETURNING id
            """, nativeQuery = true)
    List<Long> insertBatch(@Param("orderNos") String[] orderNos,
                           @Param("buyerUserIds") Long[] buyerUserIds,
                           @Param("merchantIds") Long[] merchantIds,
                           @Param("statuses") String[] statuses,
                           @Param("totalAmounts") BigDecimal[] totalAmounts,
                           @Param("totalPoints") Long[] totalPoints,
                           @Param("shippingAmounts") BigDecimal[] shippingAmounts,
                           @Param("shippingPoints") Long[] shippingPoints,
                           @Param("discountAmounts") BigDecimal[] discountAmounts,
                           @Param("idempotencyKeys") String[] idempotencyKeys,
                           @Param("paymentMethods") String[] paymentMethods,
                           @Param("paidAts") OffsetDateTime[] paidAts,
                           @Param("cancelledAts") OffsetDateTime[] cancelledAts,
                           @Param("cancelReasons") String[] cancelReasons,
                           @Param("settledAts") OffsetDateTime[] settledAts,
                           @Param("settlementModes") String[] settlementModes,
                           @Param("createdAts") OffsetDateTime[] createdAts,
                           @Param("updatedAt") Instant updatedAt);


    /**
     * 按主键取并加行锁（{@code SELECT … FOR UPDATE}），锁到事务结束。
     *
     * <p>订单支付状态的每次迁移都先经过它，同一张单上的发起现金支付、结算、钱包付款与取消因此排队执行，
     * 而不是各自读到「还是待支付」然后都往下走。</p>
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from ShopOrderEntity o where o.id = :id")
    Optional<ShopOrderEntity> findByIdForUpdate(@Param("id") Long id);

    /** Batch-locks multiple orders in ascending primary-key order ({@code ORDER BY id ASC FOR UPDATE}). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from ShopOrderEntity o where o.id in :ids order by o.id asc")
    List<ShopOrderEntity> findAllByIdInOrderByIdAscForUpdate(@Param("ids") Collection<Long> ids);

    /** Bulk-marks locked pending orders as PAID in a single UPDATE statement. */
    @Modifying
    @Query("""
            UPDATE ShopOrderEntity o
            SET o.status = :status,
                o.paymentMethod = :paymentMethod,
                o.paidAt = :paidAt,
                o.updatedAt = :updatedAt,
                o.version = o.version + 1
            WHERE o.id IN :ids
            """)
    int markAllPaid(@Param("ids") Collection<Long> ids,
                    @Param("status") String status,
                    @Param("paymentMethod") String paymentMethod,
                    @Param("paidAt") Instant paidAt,
                    @Param("updatedAt") Instant updatedAt);

    Page<ShopOrderEntity> findByBuyerUserIdOrderByIdDesc(Long buyerUserId, Pageable pageable);

    Page<ShopOrderEntity> findByBuyerUserIdAndStatusOrderByIdDesc(Long buyerUserId, String status, Pageable pageable);

    String BUYER_KEYWORD_WHERE = """
            WHERE LOWER(o.order_no) LIKE :pattern ESCAPE '\\'
               OR o.id = ANY(ARRAY(
                   SELECT l.order_id FROM commerce.order_line l
                   WHERE LOWER(l.product_title) LIKE :pattern ESCAPE '\\'
                      OR LOWER(l.sku_name) LIKE :pattern ESCAPE '\\'
               ))
               OR o.merchant_id = ANY(ARRAY(
                   SELECT m.id FROM commerce.merchant m
                   WHERE LOWER(m.display_name) LIKE :pattern ESCAPE '\\'
               ))
            """;

    @Query(value = """
            WITH candidate_orders AS (
                SELECT o.id, o.order_no, o.merchant_id
                FROM commerce.shop_order o
                WHERE o.buyer_user_id = :buyerUserId
                  AND (CAST(:status AS varchar) IS NULL OR o.status = :status)
            )
            SELECT o.id
            FROM candidate_orders o
            """ + BUYER_KEYWORD_WHERE + """
            ORDER BY o.id DESC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<Long> searchByBuyerIds(@Param("buyerUserId") Long buyerUserId,
                                @Param("status") String status,
                                @Param("pattern") String pattern,
                                @Param("limit") int limit,
                                @Param("offset") long offset);

    @Query(value = """
            WITH candidate_orders AS (
                SELECT o.id, o.order_no, o.merchant_id
                FROM commerce.shop_order o
                WHERE o.buyer_user_id = :buyerUserId
                  AND (CAST(:status AS varchar) IS NULL OR o.status = :status)
            )
            SELECT COUNT(*)
            FROM candidate_orders o
            """ + BUYER_KEYWORD_WHERE, nativeQuery = true)
    long countSearchByBuyer(@Param("buyerUserId") Long buyerUserId,
                            @Param("status") String status,
                            @Param("pattern") String pattern);

    /** 商户后台的全部订单。走 {@code idx_shop_order_merchant} 的前缀列。 */
    Page<ShopOrderEntity> findByMerchantIdOrderByIdDesc(Long merchantId, Pageable pageable);

    /** 商户后台按状态筛选，如「待发货」。正好命中 {@code idx_shop_order_merchant} 全部三列。 */
    Page<ShopOrderEntity> findByMerchantIdAndStatusOrderByIdDesc(Long merchantId, String status, Pageable pageable);

    /** 后台全站订单，走主键倒序。 */
    Page<ShopOrderEntity> findAllByOrderByIdDesc(Pageable pageable);

    /** 后台按状态筛：走 {@code idx_shop_order_pending_timeout (status, created_at, id)}，创建时间倒序即新的在前。 */
    Page<ShopOrderEntity> findByStatusOrderByCreatedAtDescIdDesc(String status, Pageable pageable);

    /**
     * 商户各状态订单数。
     *
     * <p>一次 GROUP BY 取齐，而不是每个状态发一条 count——工作台要显示五个数字，
     * 逐个查就是五次往返，且五个数字来自五个时点、彼此对不上。</p>
     */
    @Query("select o.status, count(o) from ShopOrderEntity o where o.merchantId = :merchantId group by o.status")
    List<Object[]> countByMerchantGroupedByStatus(@Param("merchantId") Long merchantId);

    List<ShopOrderEntity> findByBuyerUserIdAndIdempotencyKeyOrderByIdAsc(Long buyerUserId, String idempotencyKey);

    Optional<ShopOrderEntity> findByOrderNo(String orderNo);

    boolean existsByOrderNo(String orderNo);

    /** 只取订单头部所需列，供售后列表等视图批量读取，避免加载行与发货记录。 */
    @Query("""
            SELECT o.id AS id,
                   o.orderNo AS orderNo,
                   o.buyerUserId AS buyerUserId,
                   o.merchantId AS merchantId,
                   o.paymentMethod AS paymentMethod,
                   o.totalAmount AS totalAmount,
                   o.totalPoints AS totalPoints
            FROM ShopOrderEntity o
            WHERE o.id IN :ids
            """)
    List<OrderHeaderProjection> findHeadersByIdIn(@Param("ids") Collection<Long> ids);

    /** 只取 (id, order_no) 两列，供退款、结算与现金通道监管列表批量读取。 */
    @Query("SELECT o.id AS id, o.orderNo AS orderNo FROM ShopOrderEntity o WHERE o.id IN :ids")
    List<OrderNoProjection> findOrderNosByIdIn(@Param("ids") Collection<Long> ids);

    /** {@link #findHeadersByIdIn} 的投影。 */
    interface OrderHeaderProjection {
        Long getId();

        String getOrderNo();

        Long getBuyerUserId();

        Long getMerchantId();

        String getPaymentMethod();

        BigDecimal getTotalAmount();

        Long getTotalPoints();
    }

    /** {@link #findOrderNosByIdIn} 的投影。 */
    interface OrderNoProjection {
        Long getId();

        String getOrderNo();
    }

    /** 超时取消扫描：待支付且创建时间早于阈值的订单，最老的先处理，每轮至多取 {@code limit} 张。 */
    List<ShopOrderEntity> findByStatusAndCreatedAtBeforeOrderByCreatedAtAsc(String status, Instant before, Limit limit);

    /** 超时取消轻量扫描：只取待支付且创建时间早于阈值的 (id, createdAt)，最老的先处理，每轮至多取 {@code limit} 张。 */
    @Query("""
            SELECT o.id AS id, o.createdAt AS createdAt
            FROM ShopOrderEntity o
            WHERE o.status = :status
              AND o.createdAt < :before
            ORDER BY o.createdAt ASC
            """)
    List<PendingOrderCandidateProjection> findPendingCandidatesBefore(@Param("status") String status,
                                                                      @Param("before") Instant before,
                                                                      Limit limit);

    /** {@link #findPendingCandidatesBefore} 的投影。 */
    interface PendingOrderCandidateProjection {
        Long getId();

        Instant getCreatedAt();
    }

    /**
     * 超时自动确认扫描：直接按 {@code status = 'SHIPPED'} 与未确认发货记录连接，并排除存在未完结售后的订单，
     * 避免已退款历史发货单在每轮扫描中被反复读取。
     */
    @Query(value = """
            SELECT o.*
            FROM commerce.shop_order o
            JOIN commerce.order_shipment s ON s.order_id = o.id
            WHERE o.status = 'SHIPPED'
              AND s.confirmed_at IS NULL
              AND s.shipped_at < :before
              AND NOT EXISTS (
                  SELECT 1 FROM commerce.after_sale a
                  WHERE a.order_id = o.id AND a.closed_at IS NULL
              )
            ORDER BY s.shipped_at ASC, o.id ASC
            LIMIT :limit
            """, nativeQuery = true)
    List<ShopOrderEntity> findShippedOverdueWithoutOpenAfterSale(@Param("before") Instant before,
                                                                 @Param("limit") int limit);

    /**
     * 超时自动确认轻量扫描：只取满足条件的订单 id，避免装配完整订单、订单行与发货记录。
     */
    @Query(value = """
            SELECT o.id
            FROM commerce.shop_order o
            JOIN commerce.order_shipment s ON s.order_id = o.id
            WHERE o.status = 'SHIPPED'
              AND s.confirmed_at IS NULL
              AND s.shipped_at < :before
              AND NOT EXISTS (
                  SELECT 1 FROM commerce.after_sale a
                  WHERE a.order_id = o.id AND a.closed_at IS NULL
              )
            ORDER BY s.shipped_at ASC, o.id ASC
            LIMIT :limit
            """, nativeQuery = true)
    List<Long> findShippedOverdueIdsWithoutOpenAfterSale(@Param("before") Instant before,
                                                         @Param("limit") int limit);
}
