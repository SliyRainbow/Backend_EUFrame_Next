package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductFavoritePersistencePort;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Set;

/** 商品收藏存储端口的 JPA 实现。 */
@Component
class JpaProductFavoriteStorageAdapter implements ProductFavoritePersistencePort {

    private final ProductFavoriteRepository favorites;

    JpaProductFavoriteStorageAdapter(ProductFavoriteRepository favorites) {
        this.favorites = favorites;
    }

    @Override
    public boolean add(long userId, long productId) {
        ProductFavoriteEntity.ProductFavoriteId id =
                new ProductFavoriteEntity.ProductFavoriteId(userId, productId);
        // 先查后插而不是靠撞主键：重复点心形是常见操作，用异常表达一个正常结果
        // 会让调用方把 DataIntegrityViolationException 当控制流。
        if (favorites.existsById(id)) return false;
        favorites.save(new ProductFavoriteEntity(id));
        return true;
    }

    @Override
    public boolean remove(long userId, long productId) {
        return favorites.deleteByIdUserIdAndIdProductId(userId, productId) > 0;
    }

    @Override
    public PageResult<Long> findProductIdsByUser(long userId, PageWindow window) {
        Page<Long> page = favorites.findProductIdsByUser(
                userId, PageRequest.of(window.number(), window.size()));
        return PageResult.of(page.getContent(), window, page.getTotalElements());
    }

    @Override
    public long countByUser(long userId) {
        return favorites.countByUser(userId);
    }

    @Override
    public Set<Long> findFavoritedProductIds(long userId, Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) return Set.of();
        return Set.copyOf(favorites.findFavoritedProductIds(userId, productIds));
    }
}
