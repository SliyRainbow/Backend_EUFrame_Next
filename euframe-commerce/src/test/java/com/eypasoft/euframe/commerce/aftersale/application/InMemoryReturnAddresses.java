package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.ReturnAddressPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.Consignee;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** 店铺退货地址的内存替身：一家店一份，整份替换。 */
final class InMemoryReturnAddresses implements ReturnAddressPersistencePort {

    private final Map<Long, Consignee> byMerchant = new HashMap<>();

    @Override
    public Optional<Consignee> findByMerchant(long merchantId) {
        return Optional.ofNullable(byMerchant.get(merchantId));
    }

    @Override
    public Consignee save(long merchantId, Consignee returnAddress) {
        byMerchant.put(merchantId, returnAddress);
        return returnAddress;
    }

    void clear(long merchantId) {
        byMerchant.remove(merchantId);
    }
}
