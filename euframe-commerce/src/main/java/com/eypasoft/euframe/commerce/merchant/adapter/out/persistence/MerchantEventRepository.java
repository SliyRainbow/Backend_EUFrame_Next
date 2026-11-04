package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface MerchantEventRepository extends JpaRepository<MerchantEventEntity, Long> {

    /** 走 {@code idx_merchant_event_merchant (merchant_id, id)}。 */
    List<MerchantEventEntity> findByMerchantIdOrderByIdAsc(Long merchantId);
}
