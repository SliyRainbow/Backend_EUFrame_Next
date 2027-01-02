package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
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

    /**
     * 批量插入订单成交快照行并按输入顺序返回数据库生成的主键列表（{@code UNNEST ... WITH ORDINALITY ORDER BY ord RETURNING id}）。
     */
    @Transactional
    @Query(value = """
            INSERT INTO commerce.order_line (
                order_id, product_id, sku_id, product_title, sku_name, image_url,
                unit_price_amount, unit_price_points, quantity, line_total_amount, line_total_points
            )
            SELECT u.order_id, u.product_id, u.sku_id, u.product_title, u.sku_name, u.image_url,
                   u.unit_price_amount, u.unit_price_points, u.quantity, u.line_total_amount, u.line_total_points
            FROM UNNEST(
                CAST(:orderIds AS bigint[]),
                CAST(:productIds AS bigint[]),
                CAST(:skuIds AS bigint[]),
                CAST(:productTitles AS varchar[]),
                CAST(:skuNames AS varchar[]),
                CAST(:imageUrls AS varchar[]),
                CAST(:unitPriceAmounts AS numeric[]),
                CAST(:unitPricePoints AS bigint[]),
                CAST(:quantities AS integer[]),
                CAST(:lineTotalAmounts AS numeric[]),
                CAST(:lineTotalPoints AS bigint[])
            ) WITH ORDINALITY AS u(
                order_id, product_id, sku_id, product_title, sku_name, image_url,
                unit_price_amount, unit_price_points, quantity, line_total_amount, line_total_points, ord
            )
            ORDER BY u.ord
            RETURNING id
            """, nativeQuery = true)
    List<Long> insertBatch(@Param("orderIds") Long[] orderIds,
                           @Param("productIds") Long[] productIds,
                           @Param("skuIds") Long[] skuIds,
                           @Param("productTitles") String[] productTitles,
                           @Param("skuNames") String[] skuNames,
                           @Param("imageUrls") String[] imageUrls,
                           @Param("unitPriceAmounts") BigDecimal[] unitPriceAmounts,
                           @Param("unitPricePoints") Long[] unitPricePoints,
                           @Param("quantities") Integer[] quantities,
                           @Param("lineTotalAmounts") BigDecimal[] lineTotalAmounts,
                           @Param("lineTotalPoints") Long[] lineTotalPoints);
}
