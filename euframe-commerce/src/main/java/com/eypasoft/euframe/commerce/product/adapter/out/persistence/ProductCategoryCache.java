package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.domain.ProductCategory;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 启用中商品分类的只读缓存层。
 *
 * <p>独立为 Spring Bean 避免 {@link JpaProductCategoryStorageAdapter} 同类自调用绕过缓存代理；
 * {@link ProductCategory} 构造器私有且不含反序列化注解，因此以可序列化的 {@link Catalog} 记录写入 Redis。</p>
 */
@Component
class ProductCategoryCache {

    static final String CACHE_NAME = "commerce-product-category";

    private final ProductCategoryRepository categories;

    ProductCategoryCache(ProductCategoryRepository categories) {
        this.categories = categories;
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'active'", sync = true)
    Catalog loadActive() {
        List<Entry> entries = categories.findByActiveTrueOrderByPositionAscIdAsc().stream()
                .map(Entry::from)
                .toList();
        return new Catalog(entries);
    }

    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    void evict() {
        // 仅触发 Spring 缓存失效；在事务内调用时由 RedisCacheManager.transactionAware() 推迟至提交后执行。
    }

    record Catalog(List<Entry> items) {
        Catalog {
            items = List.copyOf(items == null ? List.of() : items);
        }
    }

    record Entry(
            long id,
            Long parentId,
            String slug,
            String displayName,
            String description,
            int position,
            boolean active
    ) {
        static Entry from(ProductCategoryEntity entity) {
            return new Entry(
                    entity.getId(),
                    entity.getParentId(),
                    entity.getSlug(),
                    entity.getDisplayName(),
                    entity.getDescription(),
                    entity.getPosition(),
                    Boolean.TRUE.equals(entity.getActive())
            );
        }

        ProductCategory toDomain() {
            return ProductCategory.rehydrate(id, parentId, slug, displayName, description, position, active);
        }
    }
}
