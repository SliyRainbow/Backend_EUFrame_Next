package com.eypasoft.euframe.commerce.merchant.application.port.out;

import com.eypasoft.euframe.commerce.merchant.domain.ShippingPolicy;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/** 店铺运费设置的持久化出站端口。一家店一份；没设过的店查不到（按包邮算）。 */
public interface ShippingPolicyPersistencePort {

    Optional<ShippingPolicy> findByMerchant(long merchantId);

    /** 一批店的运费设置，一次查齐；没设过的店不在结果里。 */
    Map<Long, ShippingPolicy> findByMerchants(Collection<Long> merchantIds);

    /** 新建或整份替换。 */
    ShippingPolicy save(long merchantId, ShippingPolicy policy);
}
