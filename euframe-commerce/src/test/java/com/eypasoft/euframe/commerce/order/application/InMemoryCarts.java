package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.order.application.port.out.CartPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.CartItem;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/** 购物车存储端口的内存替身。手写理由同 InMemoryOrders。 */
final class InMemoryCarts implements CartPersistencePort {

    private final Map<Long, CartItem> stored = new LinkedHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    @Override
    public void lockForWrite(long userId) {
        // 单线程用例替身；事务锁由 PostgreSQL 集成测试覆盖。
    }

    @Override
    public List<CartItem> findByUserAndIds(long userId, List<Long> itemIds) {
        return findByUser(userId).stream().filter(item -> itemIds.contains(item.id())).toList();
    }

    @Override
    public List<CartItem> findByUser(long userId) {
        return stored.values().stream()
                .filter(item -> item.userId() == userId)
                .sorted(Comparator.comparingLong(CartItem::id))
                .toList();
    }

    @Override
    public Optional<CartItem> findByUserAndSku(long userId, long skuId) {
        return stored.values().stream()
                .filter(item -> item.userId() == userId && item.skuId() == skuId)
                .findFirst();
    }

    @Override
    public CartItem save(CartItem item) {
        long id = item.id() == CartItem.UNSAVED_ID ? sequence.incrementAndGet() : item.id();
        CartItem saved = CartItem.rehydrate(id, item.userId(), item.skuId(), item.quantity());
        stored.put(id, saved);
        return saved;
    }

    @Override
    public void deleteByIds(long userId, List<Long> itemIds) {
        itemIds.forEach(id -> {
            CartItem existing = stored.get(id);
            // 归属与 id 一起成立才删：拿别人的条目 id 删别人的购物车不行
            if (existing != null && existing.userId() == userId) stored.remove(id);
        });
    }
}
