package com.eypasoft.euframe.commerce.merchant.application.port.out;

import com.eypasoft.euframe.commerce.merchant.domain.SpendDiscount;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/** 店铺满减的持久化出站端口。一家店至多一份（含几档）。 */
public interface SpendDiscountPersistencePort {

    Optional<SpendDiscount> findByMerchant(long merchantId);

    /** 一批店的满减，一次查齐；没设的店不在结果里。是否在活动期由调用方按时刻判断。 */
    Map<Long, SpendDiscount> findByMerchants(Collection<Long> merchantIds);

    /** 新建或整份替换（档位一起换）。 */
    SpendDiscount save(long merchantId, SpendDiscount discount);

    void deleteByMerchant(long merchantId);
}
