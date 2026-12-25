package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.ReturnAddressPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Optional;

/** 店铺退货地址存储端口的 JPA 实现。职责只有实体与值对象互转。 */
@Component
class JpaReturnAddressStorageAdapter implements ReturnAddressPersistencePort {

    private final MerchantReturnAddressRepository addresses;
    private final Clock clock;

    @Autowired
    JpaReturnAddressStorageAdapter(MerchantReturnAddressRepository addresses) {
        this(addresses, Clock.systemUTC());
    }

    JpaReturnAddressStorageAdapter(MerchantReturnAddressRepository addresses, Clock clock) {
        this.addresses = addresses;
        this.clock = clock;
    }

    @Override
    public Optional<Consignee> findByMerchant(long merchantId) {
        return addresses.findById(merchantId).map(JpaReturnAddressStorageAdapter::toConsignee);
    }

    @Override
    public Consignee save(long merchantId, Consignee returnAddress) {
        MerchantReturnAddressEntity entity = addresses.findById(merchantId)
                .orElseGet(() -> new MerchantReturnAddressEntity(merchantId));
        entity.apply(returnAddress.name(), returnAddress.phone(), returnAddress.province(), returnAddress.city(),
                returnAddress.district(), returnAddress.detail(), returnAddress.postalCode(), clock.instant());
        return toConsignee(addresses.save(entity));
    }

    private static Consignee toConsignee(MerchantReturnAddressEntity entity) {
        return new Consignee(entity.getReceiverName(), entity.getReceiverPhone(), entity.getProvince(),
                entity.getCity(), entity.getDistrict(), entity.getDetail(), entity.getPostalCode());
    }
}
