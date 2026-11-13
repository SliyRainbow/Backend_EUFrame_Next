package com.eypasoft.euframe.commerce.order.domain;

/**
 * 不可变的收货地址簿条目，用于生成订单的 {@link Consignee} 快照。
 *
 * <p>默认地址唯一性属于跨行规则，由数据库部分唯一索引保证。</p>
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
