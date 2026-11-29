package com.eypasoft.euframe.commerce.order.domain;

/**
 * 购物车条目：买家对某个规格的购买意向。
 *
 * <p>条目保存规格和数量，数量范围为 1 至 {@link OrderLine#MAX_QUANTITY}。
 * 价格、库存和销售状态在展示和结算时按当前商品数据计算。</p>
 */
public record CartItem(
        long id,
        long userId,
        long skuId,
        int quantity
) {
    public static final long UNSAVED_ID = 0L;

    public CartItem {
        OrderLine.requireValidQuantity(quantity);
    }

    public static CartItem create(long userId, long skuId, int quantity) {
        if (userId <= 0) throw new IllegalArgumentException("userId must be positive");
        if (skuId <= 0) throw new IllegalArgumentException("skuId must be positive");
        return new CartItem(UNSAVED_ID, userId, skuId, quantity);
    }

    public static CartItem rehydrate(long id, long userId, long skuId, int quantity) {
        if (id <= 0) throw new IllegalArgumentException("rehydrated cart item needs a persisted id");
        return new CartItem(id, userId, skuId, quantity);
    }

    public CartItem withQuantity(int newQuantity) {
        return new CartItem(id, userId, skuId, newQuantity);
    }
}
