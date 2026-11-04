package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

/** Spring Data 仓储。只被同包的适配器调用。 */
interface ProductFavoriteRepository
        extends JpaRepository<ProductFavoriteEntity, ProductFavoriteEntity.ProductFavoriteId> {

    /**
     * 我收藏的、当前仍在售的商品 id，新收藏的在前。
     *
     * <p>过滤在售与店面「非在售对买家等同不存在」同一口径；{@link #countByUser} 用的是
     * 同一个条件，两者必须一致——否则「收藏 5 件」点进去只有 3 件。</p>
     */
    @Query("select f.id.productId from ProductFavoriteEntity f "
            + "where f.id.userId = :userId "
            + "and exists (select 1 from ProductEntity p where p.id = f.id.productId and p.status = 'LISTED') "
            + "order by f.createdAt desc, f.id.productId desc")
    Page<Long> findProductIdsByUser(@Param("userId") Long userId, Pageable pageable);

    /** 与 {@link #findProductIdsByUser} 同一条可见性条件。 */
    @Query("select count(f) from ProductFavoriteEntity f "
            + "where f.id.userId = :userId "
            + "and exists (select 1 from ProductEntity p where p.id = f.id.productId and p.status = 'LISTED')")
    long countByUser(@Param("userId") Long userId);

    /** 这一批商品里我收藏了哪些：一次 IN，不逐件问。 */
    @Query("select f.id.productId from ProductFavoriteEntity f "
            + "where f.id.userId = :userId and f.id.productId in :productIds")
    List<Long> findFavoritedProductIds(@Param("userId") Long userId,
                                       @Param("productIds") Collection<Long> productIds);

    /**
     * 取消收藏。
     *
     * <p>派生删除查询必须自带 {@code @Modifying + @Transactional}，否则 Spring Data
     * 会退化成「先查出实体再逐条 remove」，且要求调用处已有事务。</p>
     */
    @Modifying
    @Transactional
    int deleteByIdUserIdAndIdProductId(Long userId, Long productId);
}
