package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import com.eypasoft.euframe.commerce.order.application.port.out.ShippingAddressPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.commerce.order.domain.ShippingAddress;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

/** 收货地址簿存储端口的 JPA 实现。 */
@Component
class JpaShippingAddressStorageAdapter implements ShippingAddressPersistencePort {

    private final ShippingAddressRepository addresses;
    private final Clock clock;

    @Autowired
    JpaShippingAddressStorageAdapter(ShippingAddressRepository addresses) {
        this(addresses, Clock.systemUTC());
    }

    JpaShippingAddressStorageAdapter(ShippingAddressRepository addresses, Clock clock) {
        this.addresses = addresses;
        this.clock = clock;
    }

    @Override
    public ShippingAddress save(ShippingAddress address) {
        ShippingAddressEntity entity = address.id() == ShippingAddress.UNSAVED_ID
                ? new ShippingAddressEntity(address.userId(), clock.instant())
                : loadForUpdate(address);
        apply(entity, address);
        entity.setUpdatedAt(clock.instant());
        return toDomain(addresses.save(entity));
    }

    @Override
    public Optional<ShippingAddress> findById(long addressId) {
        return addresses.findById(addressId).map(JpaShippingAddressStorageAdapter::toDomain);
    }

    @Override
    public List<ShippingAddress> findByUser(long userId) {
        return addresses.findByUserIdOrderByDefaultAddressDescIdDesc(userId).stream()
                .map(JpaShippingAddressStorageAdapter::toDomain)
                .toList();
    }

    @Override
    public Optional<ShippingAddress> findDefaultOf(long userId) {
        return addresses.findByUserIdAndDefaultAddressIsTrue(userId)
                .map(JpaShippingAddressStorageAdapter::toDomain);
    }

    @Override
    public boolean deleteByIdAndUser(long addressId, long userId) {
        return addresses.deleteByIdAndUserId(addressId, userId) > 0;
    }

    @Override
    public void clearDefaultExcept(long userId, long keepId) {
        addresses.clearDefaultExcept(userId, keepId);
    }

    /**
     * 更新前重新载入。
     *
     * <p>归属在应用层已经判过，这里再核一次是为了挡住「拿着别人的 id 造一个领域对象
     * 直接 save」这条路——适配器是最后一道能发现的地方。</p>
     */
    private ShippingAddressEntity loadForUpdate(ShippingAddress address) {
        ShippingAddressEntity entity = addresses.findById(address.id()).orElseThrow(() ->
                new IllegalStateException("shipping address disappeared before save: " + address.id()));
        if (!entity.getUserId().equals(address.userId())) {
            throw new IllegalStateException("shipping address owner mismatch: " + address.id());
        }
        return entity;
    }

    private static void apply(ShippingAddressEntity entity, ShippingAddress address) {
        Consignee consignee = address.consignee();
        entity.setReceiverName(consignee.name());
        entity.setReceiverPhone(consignee.phone());
        entity.setProvince(consignee.province());
        entity.setCity(consignee.city());
        entity.setDistrict(consignee.district());
        entity.setDetail(consignee.detail());
        entity.setPostalCode(consignee.postalCode());
        entity.setDefaultAddress(address.defaultAddress());
    }

    private static ShippingAddress toDomain(ShippingAddressEntity entity) {
        return ShippingAddress.rehydrate(
                entity.getId(),
                entity.getUserId(),
                new Consignee(entity.getReceiverName(), entity.getReceiverPhone(), entity.getProvince(),
                        entity.getCity(), entity.getDistrict(), entity.getDetail(), entity.getPostalCode()),
                entity.isDefaultAddress());
    }
}
