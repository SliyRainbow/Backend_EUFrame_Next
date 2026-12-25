package com.eypasoft.euframe.commerce.aftersale.application.port.out;

import com.eypasoft.euframe.commerce.order.domain.Consignee;

import java.util.Optional;

/**
 * 店铺退货地址的持久化出站端口。一家店一份。
 *
 * <p>与收货地址用同一个值对象（{@link Consignee}）：「怎样算一份有效的地址」只有一处定义。</p>
 */
public interface ReturnAddressPersistencePort {

    Optional<Consignee> findByMerchant(long merchantId);

    /** 新建或整份替换。 */
    Consignee save(long merchantId, Consignee returnAddress);
}
