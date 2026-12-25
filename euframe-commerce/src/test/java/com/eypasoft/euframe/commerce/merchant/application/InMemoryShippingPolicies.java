package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.merchant.application.port.out.ShippingPolicyPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.ShippingPolicy;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** 店铺运费设置的内存替身：一家店一份，没设过的店查不到（按包邮算）。 */
public final class InMemoryShippingPolicies implements ShippingPolicyPersistencePort {

    private final Map<Long, ShippingPolicy> policies = new HashMap<>();

    @Override
    public Optional<ShippingPolicy> findByMerchant(long merchantId) {
        return Optional.ofNullable(policies.get(merchantId));
    }

    @Override
    public Map<Long, ShippingPolicy> findByMerchants(Collection<Long> merchantIds) {
        return merchantIds.stream().distinct().filter(policies::containsKey)
                .collect(Collectors.toMap(id -> id, policies::get));
    }

    @Override
    public ShippingPolicy save(long merchantId, ShippingPolicy policy) {
        policies.put(merchantId, policy);
        return policy;
    }

    /** 接在给定商户替身上的运费服务。 */
    public MerchantShippingService service(MerchantStorageStub merchants) {
        return new MerchantShippingService(this, merchants.workspace());
    }
}
