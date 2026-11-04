package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import com.eypasoft.euframe.commerce.order.application.port.out.CartStoragePort;
import com.eypasoft.euframe.commerce.order.domain.CartItem;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

/** 购物车存储端口的 JPA 实现。职责只有实体与领域互转。 */
@Component
class JpaCartStorageAdapter implements CartStoragePort {

    private final CartItemRepository items;
    private final Clock clock;

    @Autowired
    JpaCartStorageAdapter(CartItemRepository items) {
        this(items, Clock.systemUTC());
    }

    JpaCartStorageAdapter(CartItemRepository items, Clock clock) {
        this.items = items;
        this.clock = clock;
    }

    @Override
    public List<CartItem> findByUser(long userId) {
        return items.findByUserIdOrderByIdAsc(userId).stream()
                .map(JpaCartStorageAdapter::toDomain)
                .toList();
    }

    @Override
    public Optional<CartItem> findByUserAndSku(long userId, long skuId) {
        return items.findByUserIdAndSkuId(userId, skuId).map(JpaCartStorageAdapter::toDomain);
    }

    @Override
    public CartItem save(CartItem item) {
        CartItemEntity entity = item.id() == CartItem.UNSAVED_ID
                ? new CartItemEntity(item.userId(), item.skuId())
                : loadForUpdate(item.id());
        entity.setQuantity(item.quantity());
        entity.setUpdatedAt(clock.instant());
        return toDomain(items.save(entity));
    }

    @Override
    public void deleteByIds(long userId, List<Long> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) return;
        items.deleteByUserIdAndIdIn(userId, itemIds);
    }

    private CartItemEntity loadForUpdate(long id) {
        return items.findById(id).orElseThrow(() ->
                new IllegalStateException("cart item disappeared before save: " + id));
    }

    private static CartItem toDomain(CartItemEntity entity) {
        return CartItem.rehydrate(entity.getId(), entity.getUserId(), entity.getSkuId(), entity.getQuantity());
    }
}
