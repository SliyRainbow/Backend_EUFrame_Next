package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.Optional;

/** Spring Data 仓储。只被同包的适配器调用。 */
interface WalletRechargeRepository extends JpaRepository<WalletRechargeEntity, Long> {

    Optional<WalletRechargeEntity> findByPayNo(String payNo);

    @Modifying
    @Query(value = """
            INSERT INTO commerce.additional_recharge_receipt(wallet_recharge_id, channel_trade_no)
            VALUES (:rechargeId, :tradeNo) ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertAdditionalReceipt(long rechargeId, String tradeNo);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM WalletRechargeEntity r WHERE r.payNo = :payNo")
    Optional<WalletRechargeEntity> findByPayNoForUpdate(@Param("payNo") String payNo);
}
