package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * Spring Data 仓储。只被同包的适配器调用。
 *
 * <p>排序键与 {@code idx_product_category_active} 对齐，避免数据库额外排序。</p>
 */
interface ProductCategoryRepository extends JpaRepository<ProductCategoryEntity, Long> {

    List<ProductCategoryEntity> findByActiveTrueOrderByPositionAscIdAsc();

    List<ProductCategoryEntity> findAllByOrderByPositionAscIdAsc();

    Optional<ProductCategoryEntity> findBySlug(String slug);
}
