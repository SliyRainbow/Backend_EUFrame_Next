package com.eypasoft.euframe.user.decoration.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.application.port.out.DecorationCatalogPersistencePort;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** 装扮目录存储端口的 JPA 实现。职责只有实体与领域互转。 */
@Component
class JpaDecorationCatalogStorageAdapter implements DecorationCatalogPersistencePort {

    /** 种类、排序值、id：按种类筛选时种类是常量，顺序就落在部分索引 idx_catalog_item_listed 上。 */
    private static final Sort CATALOG_ORDER = Sort.by("kind", "sortOrder", "id");

    private final CatalogItemRepository items;
    private final OwnedItemRepository owned;
    private final PurchaseRepository purchases;
    private final Clock clock;

    @Autowired
    JpaDecorationCatalogStorageAdapter(CatalogItemRepository items, OwnedItemRepository owned,
                                       PurchaseRepository purchases) {
        this(items, owned, purchases, Clock.systemUTC());
    }

    JpaDecorationCatalogStorageAdapter(CatalogItemRepository items, OwnedItemRepository owned,
                                       PurchaseRepository purchases, Clock clock) {
        this.items = items;
        this.owned = owned;
        this.purchases = purchases;
        this.clock = clock;
    }

    @Override
    public Optional<CatalogItem> findById(long itemId) {
        return items.findById(itemId).map(CatalogItemEntity::toDomain);
    }

    @Override
    public PageResult<CatalogItem> findListed(DecorationKind kind, PageWindow page) {
        PageRequest request = request(page);
        return toPage(kind == null ? items.findByListedTrue(request) : items.findByListedTrueAndKind(kind, request), page);
    }

    @Override
    public PageResult<CatalogItem> findAll(DecorationKind kind, PageWindow page) {
        PageRequest request = request(page);
        return toPage(kind == null ? items.findAll(request) : items.findByKind(kind, request), page);
    }

    @Override
    public CatalogItem save(CatalogItem item) {
        Instant now = clock.instant();
        CatalogItemEntity entity = item.id() == CatalogItem.UNSAVED_ID
                ? new CatalogItemEntity(item.kind(), now)
                : items.findById(item.id()).orElseThrow(
                        () -> new BusinessException(404, "decoration.item_not_found", "装扮不存在"));
        entity.apply(item, now);
        return items.save(entity).toDomain();
    }

    @Override
    public Map<Long, Long> countOwners(Collection<Long> itemIds) {
        if (itemIds.isEmpty()) return Map.of();
        return owned.countOwners(itemIds).stream().collect(Collectors.toMap(
                OwnedItemRepository.OwnerCount::getItemId, OwnedItemRepository.OwnerCount::getOwners));
    }

    @Override
    public boolean isReferenced(long itemId) {
        return owned.existsByItem(itemId) || purchases.existsByItemId(itemId);
    }

    @Override
    public void delete(long itemId) {
        items.deleteById(itemId);
    }

    private static PageRequest request(PageWindow page) {
        return PageRequest.of(page.number(), page.size(), CATALOG_ORDER);
    }

    private static PageResult<CatalogItem> toPage(Page<CatalogItemEntity> page, PageWindow window) {
        return PageResult.of(page.getContent().stream().map(CatalogItemEntity::toDomain).toList(),
                window, page.getTotalElements());
    }
}
