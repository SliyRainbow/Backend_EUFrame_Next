package com.eypasoft.euframe.commerce.product.application.port.out;

import java.time.Instant;

/**
 * 库存的原子扣减/回补端口。
 *
 * <p>放在 product 子域（库存数据的拥有者）而不是 order：端口挨着数据，
 * 与「StorefrontService 依赖 merchant 的 MerchantDirectory」是同一种跨子域协作。
 * order 的结算/取消是它的调用方。</p>
 *
 * <p>刻意不走商品聚合的 save：聚合整体写回是「读出来改完再写回」，
 * 两个买家同时抢最后一件会互相覆盖（丢失更新）。扣减必须是一条
 * 数据库原子 UPDATE——{@code stock - :qty} 且只在库存够时才生效，
 * 返回 false 就是没抢到。不超卖这件事由数据库而不是应用层保证。</p>
 *
 * <p>同一事务操作多条规格时，调用方必须按 SKU ID 升序扣减或回补。
 * 结算、取消和退款共用这一锁顺序，不能依赖购物车或历史订单的展示顺序。</p>
 */
public interface StockPort {

    /**
     * 原子扣减。库存为 NULL（不限量）时直接成功；否则只在 {@code stock >= quantity} 时扣。
     *
     * @return 实际扣减成功（false = 库存不足，调用方整单回滚）
     */
    boolean deduct(long skuId, int quantity, Instant now);

    /** 取消/退款回补。不限量的规格保留 NULL，更新时间与并发控制版本照常前进。 */
    void restore(long skuId, int quantity, Instant now);
}
