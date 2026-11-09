package com.eypasoft.euframe.commerce.settlement.adapter.out.persistence;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Spring Data 仓储。仅供同包适配器使用。
 *
 * <p>「可以结算的单」与「还没结算的进账」按实体名引用订单、发货记录与售后单实体：结算看的就是它们的状态。
 * 条件里的状态写成字面量而不是参数——{@code idx_shop_order_unsettled} 是部分索引，
 * 查询条件要与索引条件字面一致，规划器才认得出来能用它。</p>
 */
interface MerchantSettlementRepository extends JpaRepository<MerchantSettlementEntity, Long> {

    @Query("SELECT o.id FROM ShopOrderEntity o, OrderShipmentEntity s"
            + " WHERE s.orderId = o.id AND o.status = 'FULFILLED' AND o.settledAt IS NULL AND o.settlementMode = 'AUTOMATIC'"
            + " AND s.confirmedAt < :receivedBefore"
            + " AND NOT EXISTS (SELECT 1 FROM AfterSaleEntity a WHERE a.orderId = o.id"
            + "     AND a.status NOT IN ('REFUNDED', 'WITHDRAWN', 'CLOSED'))"
            + " ORDER BY s.confirmedAt ASC, o.id ASC")
    List<Long> findSettleableOrderIds(@Param("receivedBefore") Instant receivedBefore, Limit limit);

    /** 走 {@code idx_merchant_settlement_merchant (merchant_id, id)}。 */
    Page<MerchantSettlementEntity> findByMerchantIdOrderByIdDesc(Long merchantId, Pageable pageable);

    @Query("SELECT COALESCE(SUM(m.grossAmount), 0) AS grossAmount, COALESCE(SUM(m.commissionAmount), 0)"
            + " AS commissionAmount, COALESCE(SUM(m.netAmount), 0) AS netAmount, COALESCE(SUM(m.points), 0) AS points,"
            + " COUNT(m) AS orders FROM MerchantSettlementEntity m WHERE m.merchantId = :merchant")
    SettledRow settledTotals(@Param("merchant") Long merchantId);

    /** 走 {@code idx_shop_order_merchant (merchant_id, status, id)}。 */
    @Query("SELECT COALESCE(SUM(CASE WHEN o.paymentMethod IN ('BALANCE', 'CASH') THEN o.totalAmount ELSE 0 END), 0)"
            + " AS amount, COALESCE(SUM(CASE WHEN o.paymentMethod = 'POINTS' THEN o.totalPoints ELSE 0 END), 0)"
            + " AS points FROM ShopOrderEntity o WHERE o.merchantId = :merchant"
            + " AND o.status IN ('PAID', 'SHIPPED', 'FULFILLED') AND o.settledAt IS NULL AND o.settlementMode = 'AUTOMATIC'")
    PendingRow pendingTotals(@Param("merchant") Long merchantId);

    interface SettledRow {
        BigDecimal getGrossAmount();

        BigDecimal getCommissionAmount();

        BigDecimal getNetAmount();

        Long getPoints();

        Long getOrders();
    }

    interface PendingRow {
        BigDecimal getAmount();

        Long getPoints();
    }
}
