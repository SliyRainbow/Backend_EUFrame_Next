package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface AfterSaleEventRepository extends JpaRepository<AfterSaleEventEntity, Long> {

    /** 走 {@code idx_after_sale_event_after_sale (after_sale_id, id)}。 */
    List<AfterSaleEventEntity> findByAfterSaleIdOrderByIdAsc(Long afterSaleId);
}
