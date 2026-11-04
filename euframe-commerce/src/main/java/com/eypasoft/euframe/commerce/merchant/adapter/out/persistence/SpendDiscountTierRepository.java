package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface SpendDiscountTierRepository extends JpaRepository<SpendDiscountTierEntity, SpendDiscountTierEntity.Key> {

    /** 一批店的档位，按店、按门槛从低到高。走主键 (merchant_id, threshold_amount)。 */
    List<SpendDiscountTierEntity> findByMerchantIdInOrderByMerchantIdAscThresholdAmountAsc(Collection<Long> merchantIds);

    /** 整份替换前清掉旧档位：批量删除立即执行，不与随后的插入抢顺序。 */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("delete from SpendDiscountTierEntity t where t.merchantId = :merchantId")
    int deleteByMerchant(@Param("merchantId") Long merchantId);
}
