package com.eypasoft.euframe.commerce.aftersale.domain;

import com.eypasoft.euframe.commerce.order.domain.Consignee;

import java.util.Objects;

/**
 * 退货寄到哪：同意退货退款时，从店铺的退货地址快照下来。
 *
 * <p>是快照而不是对店铺地址的引用：店铺事后改了地址，不能改写已经告诉买家的那一份——
 * 买家可能已经照着它寄出了。地址合在一行，因为它此后只用来给买家看、抄到快递单上。</p>
 *
 * @param address 一行完整地址：省市区详址
 */
public record ReturnDestination(String receiverName, String receiverPhone, String address) {

    public ReturnDestination {
        Objects.requireNonNull(receiverName, "receiverName");
        Objects.requireNonNull(receiverPhone, "receiverPhone");
        Objects.requireNonNull(address, "address");
    }

    public static ReturnDestination of(Consignee returnAddress) {
        return new ReturnDestination(returnAddress.name(), returnAddress.phone(), returnAddress.fullAddress());
    }
}
