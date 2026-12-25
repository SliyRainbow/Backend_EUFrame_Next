package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.merchant.application.port.out.SpendDiscountPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.SpendDiscount;

import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** 店铺满减的内存替身：一家店一份，整份替换；是否在活动期由调用方按时刻判断（与真库一致）。 */
public final class InMemorySpendDiscounts implements SpendDiscountPersistencePort {

    private final Map<Long, SpendDiscount> discounts = new HashMap<>();

    @Override
    public Optional<SpendDiscount> findByMerchant(long merchantId) {
        return Optional.ofNullable(discounts.get(merchantId));
    }

    @Override
    public Map<Long, SpendDiscount> findByMerchants(Collection<Long> merchantIds) {
        return merchantIds.stream().distinct().filter(discounts::containsKey)
                .collect(Collectors.toMap(id -> id, discounts::get));
    }

    @Override
    public SpendDiscount save(long merchantId, SpendDiscount discount) {
        discounts.put(merchantId, discount);
        return discount;
    }

    @Override
    public void deleteByMerchant(long merchantId) {
        discounts.remove(merchantId);
    }

    /** 接在给定商户替身上的满减服务，按 {@code clock} 判断「此刻」。 */
    public SpendDiscountService service(MerchantStorageStub merchants, Clock clock) {
        return new SpendDiscountService(this, merchants.workspace(), clock);
    }
}
