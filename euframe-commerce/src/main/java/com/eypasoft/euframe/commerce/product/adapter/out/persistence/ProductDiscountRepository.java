package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface ProductDiscountRepository extends JpaRepository<ProductDiscountEntity, Long> {

    /** 按主键取一批再按时间窗过滤：店面一页至多几十件商品。 */
    @Query("select f from ProductDiscountEntity f where f.productId in :ids and f.startsAt <= :now and (f.endsAt is null or f.endsAt > :now)")
    List<ProductDiscountEntity> findActive(@Param("ids") Collection<Long> productIds, @Param("now") Instant now);

    /**
     * 按生效时间与商品主键倒序取可售促销商品；由覆盖索引 {@code idx_product_discount_active_window}
     * ({@code starts_at DESC, product_id DESC} {@code INCLUDE (ends_at)}) 支撑有序 Top-N 早停扫描。
     */
    @Query("""
            select d from ProductDiscountEntity d join ProductEntity p on p.id = d.productId
            where p.status = 'LISTED' and d.startsAt <= :now and (d.endsAt is null or d.endsAt > :now)
              and exists (select 1 from MerchantEntity m where m.id = p.merchantId and m.status = 'ACTIVE')
              and exists (select 1 from ProductSkuEntity s where s.productId = p.id and s.active = true
                          and (s.stockQuantity is null or s.stockQuantity > 0))
            order by d.startsAt desc, d.productId desc
            """)
    List<ProductDiscountEntity> findPromoted(@Param("now") Instant now, Pageable pageable);
}
