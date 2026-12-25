package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductFavoritePersistencePort;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * 商品收藏存储端口的内存替身。
 *
 * <p>「在售才计入」这条可见性规则在真库里写在 JPQL 的 EXISTS 子句里；这里靠
 * {@code listedProducts} 谓词模拟出同样的可观察行为，服务层的用例才能在不起容器的
 * 情况下验证「收藏的商品下架后不再计入」。真库行为由集成测试覆盖。</p>
 */
final class InMemoryProductFavorites implements ProductFavoritePersistencePort {

    /** 插入顺序即收藏顺序；查询时倒序，与 idx_product_favorite_user 一致。 */
    private final Set<String> stored = new LinkedHashSet<>();
    private final LongPredicate listedProducts;

    InMemoryProductFavorites(LongPredicate listedProducts) {
        this.listedProducts = listedProducts;
    }

    private static String key(long userId, long productId) {
        return userId + ":" + productId;
    }

    @Override
    public boolean add(long userId, long productId) {
        return stored.add(key(userId, productId));
    }

    @Override
    public boolean remove(long userId, long productId) {
        return stored.remove(key(userId, productId));
    }

    @Override
    public PageResult<Long> findProductIdsByUser(long userId, PageWindow window) {
        List<Long> visible = visibleOf(userId);
        int from = Math.min(window.number() * window.size(), visible.size());
        int to = Math.min(from + window.size(), visible.size());
        return PageResult.of(visible.subList(from, to), window, visible.size());
    }

    @Override
    public long countByUser(long userId) {
        return visibleOf(userId).size();
    }

    @Override
    public Set<Long> findFavoritedProductIds(long userId, Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) return Set.of();
        Set<Long> matched = new LinkedHashSet<>();
        for (Long productId : productIds) {
            if (productId != null && stored.contains(key(userId, productId))) matched.add(productId);
        }
        return matched;
    }

    /** 该用户收藏的、仍在售的商品 id，新收藏的在前。 */
    private List<Long> visibleOf(long userId) {
        List<Long> visible = new ArrayList<>();
        for (String entry : stored) {
            String[] parts = entry.split(":");
            if (Long.parseLong(parts[0]) != userId) continue;
            long productId = Long.parseLong(parts[1]);
            if (listedProducts.test(productId)) visible.add(productId);
        }
        // 新收藏的在前
        return visible.reversed();
    }
}
