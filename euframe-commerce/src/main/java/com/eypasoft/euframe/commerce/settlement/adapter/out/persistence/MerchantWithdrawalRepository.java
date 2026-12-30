package com.eypasoft.euframe.commerce.settlement.adapter.out.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.Optional;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface MerchantWithdrawalRepository extends JpaRepository<MerchantWithdrawalEntity, Long> {

    /** 认领、登记、驳回、撤回都先锁这一行：店主撤回与平台认领同时到达时，后到的看到的是先到的结果。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from MerchantWithdrawalEntity w where w.id = :id")
    Optional<MerchantWithdrawalEntity> findByIdForUpdate(@Param("id") Long id);

    /** 走 {@code idx_merchant_withdrawal_merchant (merchant_id, id)}。 */
    Page<MerchantWithdrawalEntity> findByMerchantIdOrderByIdDesc(Long merchantId, Pageable pageable);

    /** 走 {@code idx_merchant_withdrawal_status (status, id)}。 */
    Page<MerchantWithdrawalEntity> findByStatusOrderByIdAsc(String status, Pageable pageable);

    /** 同一个索引倒着走。 */
    Page<MerchantWithdrawalEntity> findByStatusOrderByIdDesc(String status, Pageable pageable);

    /** 走 {@code idx_merchant_withdrawal_status (status, id)} 索引计数。 */
    long countByStatus(String status);

    @Query("SELECT COALESCE(SUM(CASE WHEN w.status IN ('REQUESTED', 'PROCESSING') THEN w.amount ELSE 0 END), 0)"
            + " AS withdrawing,"
            + " COALESCE(SUM(CASE WHEN w.status = 'PAID' THEN w.amount ELSE 0 END), 0) AS paid"
            + " FROM MerchantWithdrawalEntity w WHERE w.merchantId = :merchant")
    TotalsRow totals(@Param("merchant") Long merchantId);

    interface TotalsRow {
        BigDecimal getWithdrawing();

        BigDecimal getPaid();
    }
}
