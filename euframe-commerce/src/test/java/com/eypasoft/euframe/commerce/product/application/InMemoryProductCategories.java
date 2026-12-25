package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductCategoryPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductCategory;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 商品分类存储端口的内存替身。
 *
 * <p>手写而不是 Mockito，理由与 {@link InMemoryProducts} 相同：这个端口的关键行为是
 * 「保存时给新分类分配 id」，用打桩表达要在每个用例里重复一遍保存语义。
 * 真库行为由 {@code ProductCategoryPersistenceIntegrationTest} 覆盖。</p>
 */
public final class InMemoryProductCategories implements ProductCategoryPersistencePort {

    private static final Comparator<ProductCategory> ORDER = Comparator
            .comparingInt(ProductCategory::position).thenComparingLong(ProductCategory::id);

    private final Map<Long, ProductCategory> stored = new LinkedHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    @Override
    public List<ProductCategory> findActive() {
        return stored.values().stream().filter(ProductCategory::active).sorted(ORDER).toList();
    }

    @Override
    public List<ProductCategory> findAll() {
        return stored.values().stream().sorted(ORDER).toList();
    }

    @Override
    public Optional<ProductCategory> findById(long id) {
        return Optional.ofNullable(stored.get(id));
    }

    @Override
    public Optional<ProductCategory> findBySlug(String slug) {
        return stored.values().stream().filter(c -> c.slug().equals(slug)).findFirst();
    }

    @Override
    public ProductCategory save(ProductCategory category) {
        long id = category.id() == ProductCategory.UNSAVED_ID ? sequence.incrementAndGet() : category.id();
        ProductCategory saved = ProductCategory.rehydrate(id, category.parentId(), category.slug(),
                category.displayName(), category.description(), category.position(), category.active());
        stored.put(id, saved);
        return saved;
    }

    @Override
    public void deleteById(long id) {
        stored.remove(id);
    }

    /** 直接塞入一个已落库的分类，省去测试里先 create 再 save 的铺垫。 */
    public ProductCategory seed(ProductCategory category) {
        return save(category);
    }

    public boolean contains(long id) {
        return stored.containsKey(id);
    }
}
