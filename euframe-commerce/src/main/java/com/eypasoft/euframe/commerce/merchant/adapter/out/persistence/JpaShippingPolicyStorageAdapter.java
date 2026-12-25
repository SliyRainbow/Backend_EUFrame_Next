package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import com.eypasoft.euframe.commerce.merchant.application.port.out.ShippingPolicyPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.ShippingPolicy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** 店铺运费设置存储端口的 JPA 实现。职责只有实体与领域互转。 */
@Component
class JpaShippingPolicyStorageAdapter implements ShippingPolicyPersistencePort {

    private final MerchantShippingPolicyRepository policies;
    private final Clock clock;

    @Autowired
    JpaShippingPolicyStorageAdapter(MerchantShippingPolicyRepository policies) {
        this(policies, Clock.systemUTC());
    }

    JpaShippingPolicyStorageAdapter(MerchantShippingPolicyRepository policies, Clock clock) {
        this.policies = policies;
        this.clock = clock;
    }

    @Override
    public Optional<ShippingPolicy> findByMerchant(long merchantId) {
        return policies.findById(merchantId).map(JpaShippingPolicyStorageAdapter::toDomain);
    }

    @Override
    public Map<Long, ShippingPolicy> findByMerchants(Collection<Long> merchantIds) {
        if (merchantIds.isEmpty()) return Map.of();
        return policies.findAllById(merchantIds.stream().distinct().toList()).stream()
                .collect(Collectors.toMap(MerchantShippingPolicyEntity::getMerchantId,
                        JpaShippingPolicyStorageAdapter::toDomain));
    }

    @Override
    public ShippingPolicy save(long merchantId, ShippingPolicy policy) {
        MerchantShippingPolicyEntity entity = policies.findById(merchantId)
                .orElseGet(() -> new MerchantShippingPolicyEntity(merchantId));
        entity.apply(policy.feeAmount(), policy.feePoints(), policy.freeOverAmount(), policy.freeOverPoints(),
                clock.instant());
        return toDomain(policies.save(entity));
    }

    private static ShippingPolicy toDomain(MerchantShippingPolicyEntity entity) {
        return new ShippingPolicy(entity.getFeeAmount(), entity.getFeePoints(), entity.getFreeOverAmount(),
                entity.getFreeOverPoints());
    }
}
