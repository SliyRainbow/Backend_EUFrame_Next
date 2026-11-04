package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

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

    /**
     * 删除某商品下的全部图。
     *
     * <p>{@code @Modifying} + {@code @Transactional} 是必需的，不是装饰：派生的
     * {@code deleteBy...} 默认会先查出行再逐条 remove，且要求调用处已有事务，
     * 事务外调用直接抛 TransactionRequiredException（同 {@code ProductSkuRepository}）。</p>
     */
    @Modifying
    @Transactional
    void deleteByProductId(Long productId);
}
