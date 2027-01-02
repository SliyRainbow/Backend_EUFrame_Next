package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductCategoryPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductCategory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

/**
 * 商品分类存储端口的 JPA 实现。
 *
 * <p>职责只有实体与聚合互转；任何业务判断（slug 查重、父分类是否可用、子分类怎么办）
 * 都属于应用层与聚合，不在这里。</p>
 */
@Component
class JpaProductCategoryStorageAdapter implements ProductCategoryPersistencePort {

    private final ProductCategoryRepository categories;
    private final ProductCategoryCache cache;
    private final Clock clock;

    @Autowired
    JpaProductCategoryStorageAdapter(ProductCategoryRepository categories, ProductCategoryCache cache) {
        // 仓库不注册 Clock bean：生产走系统时钟，测试用另一个构造器注入固定时钟。
        this(categories, cache, Clock.systemUTC());
    }

    JpaProductCategoryStorageAdapter(ProductCategoryRepository categories, Clock clock) {
        this(categories, new ProductCategoryCache(categories), clock);
    }

    JpaProductCategoryStorageAdapter(ProductCategoryRepository categories, ProductCategoryCache cache, Clock clock) {
        this.categories = categories;
        this.cache = cache;
        this.clock = clock;
    }

    @Override
    public List<ProductCategory> findActive() {
        return cache.loadActive().items().stream()
                .map(ProductCategoryCache.Entry::toDomain)
                .toList();
    }

    @Override
    public List<ProductCategory> findAll() {
        return categories.findAllByOrderByPositionAscIdAsc().stream()
                .map(JpaProductCategoryStorageAdapter::toDomain)
                .toList();
    }

    @Override
    public Optional<ProductCategory> findById(long id) {
        return categories.findById(id).map(JpaProductCategoryStorageAdapter::toDomain);
    }

    @Override
    public Optional<ProductCategory> findBySlug(String slug) {
        return categories.findBySlug(slug).map(JpaProductCategoryStorageAdapter::toDomain);
    }

    @Override
    public ProductCategory save(ProductCategory category) {
        ProductCategoryEntity entity = category.id() == ProductCategory.UNSAVED_ID
                ? new ProductCategoryEntity(category.slug(), category.displayName())
                : loadForUpdate(category.id());
        applyMutableState(entity, category);
        entity.setUpdatedAt(clock.instant());
        ProductCategory saved = toDomain(categories.save(entity));
        cache.evict();
        return saved;
    }

    @Override
    public void deleteById(long id) {
        categories.deleteById(id);
        cache.evict();
    }

    private ProductCategoryEntity loadForUpdate(long id) {
        return categories.findById(id).orElseThrow(() ->
                new IllegalStateException("category disappeared before save: " + id));
    }

    private static void applyMutableState(ProductCategoryEntity entity, ProductCategory category) {
        entity.setParentId(category.parentId());
        entity.setSlug(category.slug());
        entity.setDisplayName(category.displayName());
        entity.setDescription(category.description());
        entity.setPosition(category.position());
        entity.setActive(category.active());
    }

    private static ProductCategory toDomain(ProductCategoryEntity entity) {
        return ProductCategory.rehydrate(entity.getId(), entity.getParentId(), entity.getSlug(),
                entity.getDisplayName(), entity.getDescription(), entity.getPosition(),
                Boolean.TRUE.equals(entity.getActive()));
    }
}
