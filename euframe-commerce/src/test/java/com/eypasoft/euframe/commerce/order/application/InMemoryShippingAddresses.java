package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.order.application.port.out.ShippingAddressPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.ShippingAddress;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 收货地址簿存储端口的内存替身。手写理由同 InMemoryOrders。
 *
 * <p>「一人至多一个默认地址」在真库里由部分唯一索引保证，这里由
 * {@link #clearDefaultExcept} 模拟出同样的可观察行为——服务层的用例
 * 才能在不起容器的情况下验证「设了新默认，旧的就不再是默认」。</p>
 */
final class InMemoryShippingAddresses implements ShippingAddressPersistencePort {

    private final Map<Long, ShippingAddress> stored = new LinkedHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    @Override
    public ShippingAddress save(ShippingAddress address) {
        long id = address.id() == ShippingAddress.UNSAVED_ID ? sequence.incrementAndGet() : address.id();
        ShippingAddress saved = ShippingAddress.rehydrate(
                id, address.userId(), address.consignee(), address.defaultAddress());
        stored.put(id, saved);
        return saved;
    }

    @Override
    public Optional<ShippingAddress> findById(long addressId) {
        return Optional.ofNullable(stored.get(addressId));
    }

    @Override
    public List<ShippingAddress> findByUser(long userId) {
        return stored.values().stream()
                .filter(address -> address.userId() == userId)
                // 与真实索引同序：默认在前，其余新的在前
                .sorted(Comparator.comparing(ShippingAddress::defaultAddress).reversed()
                        .thenComparing(Comparator.comparingLong(ShippingAddress::id).reversed()))
                .toList();
    }

    @Override
    public Optional<ShippingAddress> findDefaultOf(long userId) {
        return stored.values().stream()
                .filter(address -> address.userId() == userId && address.defaultAddress())
                .findFirst();
    }

    @Override
    public boolean deleteByIdAndUser(long addressId, long userId) {
        ShippingAddress existing = stored.get(addressId);
        // 归属与 id 一起成立才删：拿别人的地址 id 删别人的地址不行
        if (existing == null || existing.userId() != userId) return false;
        stored.remove(addressId);
        return true;
    }

    @Override
    public void clearDefaultExcept(long userId, long keepId) {
        stored.replaceAll((id, address) ->
                address.userId() == userId && id != keepId && address.defaultAddress()
                        ? address.withDefault(false)
                        : address);
    }
}
