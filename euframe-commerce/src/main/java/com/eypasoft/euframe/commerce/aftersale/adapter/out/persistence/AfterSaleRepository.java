package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Spring Data 仓储。仅供同包适配器使用。
 *
 * <p>买家与店铺的售后列表按实体名引用订单实体（售后单不重复存买家、店铺——订单里有，且不会变）：
 * 走订单的 {@code idx_shop_order_buyer} / {@code idx_shop_order_merchant} 与售后的 {@code idx_after_sale_order}。</p>
 */
interface AfterSaleRepository extends JpaRepository<AfterSaleEntity, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AfterSaleEntity a where a.id = :id")
    Optional<AfterSaleEntity> findByIdForUpdate(@Param("id") Long id);

    List<AfterSaleEntity> findByOrderIdOrderByIdDesc(Long orderId);

    /** 至多一行（{@code uk_after_sale_order_open}）。 */
    Optional<AfterSaleEntity> findFirstByOrderIdAndStatusNotIn(Long orderId, Collection<String> statuses);

    @Query(value = "SELECT a FROM AfterSaleEntity a WHERE a.orderId IN"
            + " (SELECT o.id FROM ShopOrderEntity o WHERE o.buyerUserId = :buyer) ORDER BY a.id DESC",
            countQuery = "SELECT count(a) FROM AfterSaleEntity a WHERE a.orderId IN"
                    + " (SELECT o.id FROM ShopOrderEntity o WHERE o.buyerUserId = :buyer)")
    Page<AfterSaleEntity> findByBuyer(@Param("buyer") Long buyerUserId, Pageable pageable);

    @Query(value = "SELECT a FROM AfterSaleEntity a WHERE (:status IS NULL OR a.status = :status) AND a.orderId IN"
            + " (SELECT o.id FROM ShopOrderEntity o WHERE o.merchantId = :merchant) ORDER BY a.id DESC",
            countQuery = "SELECT count(a) FROM AfterSaleEntity a WHERE (:status IS NULL OR a.status = :status)"
                    + " AND a.orderId IN (SELECT o.id FROM ShopOrderEntity o WHERE o.merchantId = :merchant)")
    Page<AfterSaleEntity> findByMerchant(@Param("merchant") Long merchantId, @Param("status") String status,
                                         Pageable pageable);

    Page<AfterSaleEntity> findAllByOrderByIdDesc(Pageable pageable);

    /** 走 {@code idx_after_sale_status (status, id)}。 */
    Page<AfterSaleEntity> findByStatusOrderByIdDesc(String status, Pageable pageable);

    /** 走 {@code idx_after_sale_status (status, id)} 索引计数。 */
    long countByStatus(String status);

    /** 走 {@code idx_after_sale_due (status, due_at, id)}。 */
    @Query("SELECT a FROM AfterSaleEntity a WHERE a.status IN :statuses AND a.dueAt IS NOT NULL AND a.dueAt <= :now"
            + " ORDER BY a.dueAt ASC, a.id ASC")
    List<AfterSaleEntity> findOverdue(@Param("statuses") Collection<String> statuses, @Param("now") Instant now,
                                      Limit limit);
}
