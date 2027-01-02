package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

/**
 * Spring Data 仓储。只被同包的适配器调用。
 *
 * <p>批量按 productId 取图：详情页一次只查一件，但管理端列表会一次装配多件，
 * 逐件查会退化成 N+1（与 {@code ProductSkuRepository} 同一条理由）。</p>
 */
interface ProductImageRepository extends JpaRepository<ProductImageEntity, Long> {

    List<ProductImageEntity> findByProductIdOrderBySortOrderAsc(Long productId);

    List<ProductImageEntity> findByProductIdInOrderBySortOrderAsc(Collection<Long> productIds);
}
