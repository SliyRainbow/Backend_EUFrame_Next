package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import com.eypasoft.euframe.commerce.order.application.port.out.CartPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.CartItem;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

/** 购物车条目持久化及买家级事务锁。 */
@Component
class JpaCartStorageAdapter implements CartPersistencePort {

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
    public void lockForWrite(long userId) {
        items.lockForWrite(userId);
    }

    @Override
    public List<CartItem> findByUserAndIds(long userId, List<Long> itemIds) {
        return items.findByUserIdAndIdIn(userId, itemIds).stream()
                .map(JpaCartStorageAdapter::toDomain)
                .toList();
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
                : requireItem(item.id());
        entity.setQuantity(item.quantity());
        entity.setUpdatedAt(clock.instant());
        return toDomain(items.save(entity));
    }

    @Override
    public void deleteByIds(long userId, List<Long> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) return;
        items.deleteByUserIdAndIdIn(userId, itemIds);
    }

    private CartItemEntity requireItem(long id) {
        return items.findById(id).orElseThrow(() ->
                new IllegalStateException("cart item disappeared before save: " + id));
    }

    private static CartItem toDomain(CartItemEntity entity) {
        return CartItem.rehydrate(entity.getId(), entity.getUserId(), entity.getSkuId(), entity.getQuantity());
    }
}
