package com.eypasoft.euframe.user.decoration.adapter.out.persistence;

import com.eypasoft.euframe.user.api.DecorationKind;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface CatalogItemRepository extends JpaRepository<CatalogItemEntity, Long> {

    Page<CatalogItemEntity> findByListedTrue(Pageable page);

    /** 走部分索引 idx_catalog_item_listed (kind, sort_order, id) WHERE listed。 */
    Page<CatalogItemEntity> findByListedTrueAndKind(DecorationKind kind, Pageable page);

    Page<CatalogItemEntity> findByKind(DecorationKind kind, Pageable page);
}
