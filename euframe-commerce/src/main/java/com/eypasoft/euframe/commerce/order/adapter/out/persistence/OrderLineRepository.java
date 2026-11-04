package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/** Spring Data 仓储。只被同包的适配器调用。 */
interface OrderLineRepository extends JpaRepository<OrderLineEntity, Long> {

    /**
     * 只取 (id, sku_name) 两列：评价列表只要规格名，把整行（含 jsonb 发放参数）查出来是白付的代价。
     */
    @Query("SELECT l.id AS id, l.skuName AS skuName FROM OrderLineEntity l WHERE l.id IN :ids")
    List<LineSkuName> findSkuNamesByIdIn(@Param("ids") Collection<Long> ids);

    /** {@link #findSkuNamesByIdIn} 的投影。 */
    interface LineSkuName {
        Long getId();

        String getSkuName();
    }

    List<OrderLineEntity> findByOrderIdOrderByIdAsc(Long orderId);

    List<OrderLineEntity> findByOrderIdInOrderByIdAsc(List<Long> orderIds);
}
