package com.eypasoft.euframe.commerce.product.application.port.out;

import java.time.Instant;

/**
 * 商品库存的原子扣减与回补端口，由订单结算、取消和退款调用。
 *
 * <p>扣减仅在库存充足时生效，通过数据库原子更新保证并发安全。
 * 同一事务处理多个规格时，调用方必须按 SKU ID 升序操作，保持一致的锁顺序。</p>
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
