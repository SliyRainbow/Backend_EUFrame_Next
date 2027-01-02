package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

/**
 * Spring Data 仓储。只被同包的适配器调用。
 *
 * <p>批量按 productId 取规格：商品列表页一次要装配多件商品的规格，
 * 逐件查会退化成 N+1。</p>
 */
interface ProductSkuRepository extends JpaRepository<ProductSkuEntity, Long> {

    List<ProductSkuEntity> findByProductIdOrderByPositionAscIdAsc(Long productId);

    List<ProductSkuEntity> findByProductIdInOrderByPositionAscIdAsc(Collection<Long> productIds);

    /** 仅投影在售规格的定价与库存列，供店面卡片列表批量装配。 */
    @Query("SELECT s.productId AS productId, s.priceAmount AS priceAmount, s.pricePoints AS pricePoints,"
            + " s.originalAmount AS originalAmount, s.stockQuantity AS stockQuantity"
            + " FROM ProductSkuEntity s WHERE s.productId IN :productIds AND s.active = true")
    List<ActiveSkuPricingRow> findActivePricingByProductIdIn(@Param("productIds") Collection<Long> productIds);

    interface ActiveSkuPricingRow {
        Long getProductId();

        BigDecimal getPriceAmount();

        Long getPricePoints();

        BigDecimal getOriginalAmount();

        Integer getStockQuantity();
    }

    /** 在事务内按实体删除商品规格，保留 JPA 生命周期与数据库引用约束。 */
    @Transactional
    void deleteByProductId(Long productId);

    /**
     * 原子扣减库存：一条 UPDATE 完成「库存够才扣」。返回 0 行 = 没抢到（库存不足）。
     *
     * <p>刻意不走聚合 save：聚合是「读出来改完再写回」，两个买家同时抢最后一件会互相覆盖
     * （丢失更新）。不超卖必须由这条数据库原子操作保证，而不是应用层的先查后写。</p>
     *
     * <p>批量更新须显式递增 version，避免并发商品编辑将已扣库存覆盖为旧值。
     * 不限量的规格（stock_quantity IS NULL）保留 NULL，更新时间与版本照常前进。</p>
     */
    @Modifying
    @Transactional
    @Query("""
            UPDATE ProductSkuEntity s
               SET s.stockQuantity = CASE WHEN s.stockQuantity IS NULL THEN NULL
                                          ELSE s.stockQuantity - :quantity END,
                   s.updatedAt = :now, s.version = s.version + 1
             WHERE s.id = :skuId
               AND (s.stockQuantity IS NULL OR s.stockQuantity >= :quantity)""")
    int deductStock(@Param("skuId") Long skuId,
                    @Param("quantity") int quantity,
                    @Param("now") Instant now);

    /**
     * 批量原子扣减多个规格的库存：单条 PostgreSQL 语句先按 {@code id ASC} 加行锁，再对库存充足
     * （或 {@code stock_quantity IS NULL} 不限量）的行扣减并递增乐观锁版本，返回实际扣减成功的 SKU ID。
     */
    @Transactional
    @Query(value = """
            WITH locked AS (
                SELECT s.id, d.quantity
                  FROM commerce.product_sku s
                  JOIN UNNEST(CAST(:skuIds AS bigint[]), CAST(:quantities AS integer[])) AS d(sku_id, quantity)
                    ON s.id = d.sku_id
                 ORDER BY s.id ASC
                   FOR UPDATE OF s
            )
            UPDATE commerce.product_sku s
               SET stock_quantity = CASE WHEN s.stock_quantity IS NULL THEN NULL
                                         ELSE s.stock_quantity - l.quantity END,
                   updated_at = :now,
                   version = s.version + 1
              FROM locked l
             WHERE s.id = l.id
               AND (s.stock_quantity IS NULL OR s.stock_quantity >= l.quantity)
            RETURNING s.id
            """, nativeQuery = true)
    List<Long> deductAll(@Param("skuIds") Long[] skuIds,
                         @Param("quantities") Integer[] quantities,
                         @Param("now") Instant now);

    /**
     * 取消/退款回补同时递增乐观锁版本。不限量的规格保留 NULL。
     */
    @Modifying
    @Transactional
    @Query("""
            UPDATE ProductSkuEntity s
               SET s.stockQuantity = CASE WHEN s.stockQuantity IS NULL THEN NULL
                                          ELSE s.stockQuantity + :quantity END,
                   s.updatedAt = :now, s.version = s.version + 1
             WHERE s.id = :skuId""")
    int restoreStock(@Param("skuId") Long skuId,
                     @Param("quantity") int quantity,
                     @Param("now") Instant now);

    /**
     * 批量原子回补多个规格的库存：单条 PostgreSQL 语句先按 {@code id ASC} 加行锁，再回补库存并递增乐观锁版本。
     * 不限量的规格（{@code stock_quantity IS NULL}）保留 NULL，更新时间与版本照常前进。
     */
    @Modifying
    @Transactional
    @Query(value = """
            WITH locked AS (
                SELECT s.id, d.quantity
                  FROM commerce.product_sku s
                  JOIN UNNEST(CAST(:skuIds AS bigint[]), CAST(:quantities AS integer[])) AS d(sku_id, quantity)
                    ON s.id = d.sku_id
                 ORDER BY s.id ASC
                   FOR UPDATE OF s
            )
            UPDATE commerce.product_sku s
               SET stock_quantity = CASE WHEN s.stock_quantity IS NULL THEN NULL
                                         ELSE s.stock_quantity + l.quantity END,
                   updated_at = :now,
                   version = s.version + 1
              FROM locked l
             WHERE s.id = l.id
            """, nativeQuery = true)
    int restoreAll(@Param("skuIds") Long[] skuIds,
                   @Param("quantities") Integer[] quantities,
                   @Param("now") Instant now);
}
