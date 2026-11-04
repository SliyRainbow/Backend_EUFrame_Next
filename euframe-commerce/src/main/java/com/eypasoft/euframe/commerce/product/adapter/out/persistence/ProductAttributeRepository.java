package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

/** Spring Data 仓储。只被同包的适配器调用。批量取的理由同 {@link ProductImageRepository}。 */
interface ProductAttributeRepository extends JpaRepository<ProductAttributeEntity, Long> {

    List<ProductAttributeEntity> findByProductIdOrderBySortOrderAsc(Long productId);

    List<ProductAttributeEntity> findByProductIdInOrderBySortOrderAsc(Collection<Long> productIds);

    @Modifying
    @Transactional
    void deleteByProductId(Long productId);
}
