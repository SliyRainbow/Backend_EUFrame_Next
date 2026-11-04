package com.eypasoft.euframe.commerce.order.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.commerce.order.domain.ShippingAddress;

/**
 * 地址簿条目的对外形态。
 *
 * <p>不下发 {@code userId}：这个接口只返回登录者自己的地址，把归属再写一遍
 * 既无信息量，又给「用它判断归属」留了个错误的口子。</p>
 */
public record ShippingAddressResponse(
        long id,
        String receiverName,
        String receiverPhone,
        String province,
        String city,
        String district,
        String detail,
        String postalCode,
        boolean defaultAddress
) {
    public static ShippingAddressResponse of(ShippingAddress address) {
        Consignee consignee = address.consignee();
        return new ShippingAddressResponse(
                address.id(),
                consignee.name(),
                consignee.phone(),
                consignee.province(),
                consignee.city(),
                consignee.district(),
                consignee.detail(),
                consignee.postalCode(),
                address.defaultAddress());
    }
}
