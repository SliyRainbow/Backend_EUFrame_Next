package com.eypasoft.euframe.commerce.order.domain;

/**
 * 地址簿条目：买家保存下来、下单时可反复选用的一份收货信息。
 *
 * <p>不可变：改地址在应用层是「取出 → 造一份新的 → 存回」，而不是就地改字段。
 * 这让「已下单的订单引用的是哪份地址」不可能被后续编辑悄悄改写——
 * 订单拿走的是 {@link Consignee} 的快照，与本条目此后的变化无关。</p>
 *
 * <p>默认地址的唯一性不在这里保证：一人至多一个默认地址是跨行规则，
 * 由 {@code uk_shipping_address_default} 部分唯一索引兜住。
 * 放在聚合里判就要先把这个人的全部地址读出来，还挡不住并发。</p>
 */
public record ShippingAddress(long id, long userId, Consignee consignee, boolean defaultAddress) {

    /** 未落库的新地址用它占位，与 ShopOrder.UNSAVED_ID 同义。 */
    public static final long UNSAVED_ID = 0L;

    public ShippingAddress {
        if (userId <= 0) throw new IllegalArgumentException("userId must be positive");
        if (consignee == null) throw new IllegalArgumentException("consignee is required");
    }

    /** 新建一条地址。 */
    public static ShippingAddress create(long userId, Consignee consignee, boolean defaultAddress) {
        return new ShippingAddress(UNSAVED_ID, userId, consignee, defaultAddress);
    }

    /** 从存储重建。适配器专用：只还原既有事实。 */
    public static ShippingAddress rehydrate(long id, long userId, Consignee consignee, boolean defaultAddress) {
        if (id <= 0) throw new IllegalArgumentException("rehydrated address needs a persisted id");
        return new ShippingAddress(id, userId, consignee, defaultAddress);
    }

    /** 改收货信息，归属与默认标记不变。 */
    public ShippingAddress withConsignee(Consignee replacement) {
        return new ShippingAddress(id, userId, replacement, defaultAddress);
    }

    /** 设为/取消默认。 */
    public ShippingAddress withDefault(boolean value) {
        return new ShippingAddress(id, userId, consignee, value);
    }
}
