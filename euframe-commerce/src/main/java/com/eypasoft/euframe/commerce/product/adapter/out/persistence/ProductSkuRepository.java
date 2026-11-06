package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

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

    /**
     * 删除某商品下的全部规格。
     *
     * <p>{@code @Modifying} + {@code @Transactional} 不是装饰：派生的 {@code deleteBy...}
     * 默认会先把行查出来再逐条 {@code remove}，既多一趟往返，也<strong>要求调用处已有事务</strong>——
     * 没有注解时这个方法在事务外调用会直接抛 TransactionRequiredException，
     * 只是平时被外层 service 的事务遮住了。加上之后它落成一条 DELETE，且自身语义完整。</p>
     */
    @Modifying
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
}
