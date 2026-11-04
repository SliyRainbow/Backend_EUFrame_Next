package com.eypasoft.euframe.commerce.order.domain;

/**
 * 购物车条目：买家对某个规格的购买意向。
 *
 * <p>刻意几乎贫血：购物车不锁价、不锁库存，结算时才以商品当前状态为准——
 * 加购时记下价格等于对买家撒谎（结算时价格可能已变）。所以它只有「数量在 1 到
 * {@link OrderLine#MAX_QUANTITY} 之间」这一条单行不变量（与订单行同一口径，结算时不会因为购物车里
 * 攒了太多件而白走一趟），可用性判断（商品还在不在售、库存够不够）在 CartService 现算。</p>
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
