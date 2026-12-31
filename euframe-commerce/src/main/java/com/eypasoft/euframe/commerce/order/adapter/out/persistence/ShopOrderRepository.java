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

import java.time.Instant;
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

    /** {@link #searchByBuyerWindowed} 与 {@link #searchByBuyerAndStatusWindowed} 的单次扫描投影。 */
    interface OrderSearchHit {
        Long getId();

        long getTotalCount();
    }

    @Query(value = """
            WITH candidate_orders AS (
                SELECT o.id, o.order_no, o.merchant_id
                FROM commerce.shop_order o
                WHERE o.buyer_user_id = :buyerUserId
            )
            SELECT o.id AS id, COUNT(*) OVER() AS "totalCount"
            FROM candidate_orders o
            WHERE LOWER(o.order_no) LIKE :pattern ESCAPE '!'
               OR EXISTS (
                   SELECT 1 FROM commerce.order_line l
                   WHERE l.order_id = o.id
                     AND (
                         LOWER(l.product_title) LIKE :pattern ESCAPE '!'
                         OR LOWER(l.sku_name) LIKE :pattern ESCAPE '!'
                     )
               )
               OR EXISTS (
                   SELECT 1 FROM commerce.merchant m
                   WHERE m.id = o.merchant_id
                     AND LOWER(m.display_name) LIKE :pattern ESCAPE '!'
               )
            ORDER BY o.id DESC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<OrderSearchHit> searchByBuyerWindowed(@Param("buyerUserId") Long buyerUserId,
                                               @Param("pattern") String pattern,
                                               @Param("limit") int limit,
                                               @Param("offset") long offset);

    @Query(value = """
            WITH candidate_orders AS (
                SELECT o.id, o.order_no, o.merchant_id
                FROM commerce.shop_order o
                WHERE o.buyer_user_id = :buyerUserId
            )
            SELECT COUNT(*)
            FROM candidate_orders o
            WHERE LOWER(o.order_no) LIKE :pattern ESCAPE '!'
               OR EXISTS (
                   SELECT 1 FROM commerce.order_line l
                   WHERE l.order_id = o.id
                     AND (
                         LOWER(l.product_title) LIKE :pattern ESCAPE '!'
                         OR LOWER(l.sku_name) LIKE :pattern ESCAPE '!'
                     )
               )
               OR EXISTS (
                   SELECT 1 FROM commerce.merchant m
                   WHERE m.id = o.merchant_id
                     AND LOWER(m.display_name) LIKE :pattern ESCAPE '!'
               )
            """, nativeQuery = true)
    long countSearchByBuyer(@Param("buyerUserId") Long buyerUserId, @Param("pattern") String pattern);

    @Query(value = """
            WITH candidate_orders AS (
                SELECT o.id, o.order_no, o.merchant_id
                FROM commerce.shop_order o
                WHERE o.buyer_user_id = :buyerUserId
                  AND o.status = :status
            )
            SELECT o.id AS id, COUNT(*) OVER() AS "totalCount"
            FROM candidate_orders o
            WHERE LOWER(o.order_no) LIKE :pattern ESCAPE '!'
               OR EXISTS (
                   SELECT 1 FROM commerce.order_line l
                   WHERE l.order_id = o.id
                     AND (
                         LOWER(l.product_title) LIKE :pattern ESCAPE '!'
                         OR LOWER(l.sku_name) LIKE :pattern ESCAPE '!'
                     )
               )
               OR EXISTS (
                   SELECT 1 FROM commerce.merchant m
                   WHERE m.id = o.merchant_id
                     AND LOWER(m.display_name) LIKE :pattern ESCAPE '!'
               )
            ORDER BY o.id DESC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<OrderSearchHit> searchByBuyerAndStatusWindowed(@Param("buyerUserId") Long buyerUserId,
                                                        @Param("status") String status,
                                                        @Param("pattern") String pattern,
                                                        @Param("limit") int limit,
                                                        @Param("offset") long offset);

    @Query(value = """
            WITH candidate_orders AS (
                SELECT o.id, o.order_no, o.merchant_id
                FROM commerce.shop_order o
                WHERE o.buyer_user_id = :buyerUserId
                  AND o.status = :status
            )
            SELECT COUNT(*)
            FROM candidate_orders o
            WHERE LOWER(o.order_no) LIKE :pattern ESCAPE '!'
               OR EXISTS (
                   SELECT 1 FROM commerce.order_line l
                   WHERE l.order_id = o.id
                     AND (
                         LOWER(l.product_title) LIKE :pattern ESCAPE '!'
                         OR LOWER(l.sku_name) LIKE :pattern ESCAPE '!'
                     )
               )
               OR EXISTS (
                   SELECT 1 FROM commerce.merchant m
                   WHERE m.id = o.merchant_id
                     AND LOWER(m.display_name) LIKE :pattern ESCAPE '!'
               )
            """, nativeQuery = true)
    long countSearchByBuyerAndStatus(@Param("buyerUserId") Long buyerUserId,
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

    /** 超时取消扫描：待支付且创建时间早于阈值的订单，最老的先处理，每轮至多取 {@code limit} 张。 */
    List<ShopOrderEntity> findByStatusAndCreatedAtBeforeOrderByCreatedAtAsc(String status, Instant before, Limit limit);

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
}
