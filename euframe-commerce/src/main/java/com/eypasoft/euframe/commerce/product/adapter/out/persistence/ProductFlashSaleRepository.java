package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface ProductFlashSaleRepository extends JpaRepository<ProductFlashSaleEntity, Long> {

    /** 按主键取一批再按时间窗过滤：店面一页至多几十件商品。 */
    @Query("select f from ProductFlashSaleEntity f where f.productId in :ids and f.startsAt <= :now and f.endsAt > :now")
    List<ProductFlashSaleEntity> findActive(@Param("ids") Collection<Long> productIds, @Param("now") Instant now);
}
