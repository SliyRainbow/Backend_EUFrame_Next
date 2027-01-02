package com.eypasoft.euframe.commerce.product.application.port.out;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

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

    /**
     * 批量原子扣减多个规格的库存，按 SKU ID 升序加锁以保持与回补一致的锁顺序。
     * 库存为 NULL（不限量）时直接成功并保留 NULL；否则只在 {@code stock >= quantity} 时扣。
     *
     * @return 实际扣减成功的 SKU ID 集合；少于请求数时表示存在库存不足，调用方应抛异常回滚整次事务
     */
    default Set<Long> deductAll(List<StockDeduction> deductions, Instant now) {
        if (deductions == null || deductions.isEmpty()) return Set.of();
        Set<Long> deducted = new LinkedHashSet<>();
        for (StockDeduction deduction : deductions) {
            if (deduct(deduction.skuId(), deduction.quantity(), now)) {
                deducted.add(deduction.skuId());
            }
        }
        return Set.copyOf(deducted);
    }

    /** 取消/退款回补。不限量的规格保留 NULL，更新时间与并发控制版本照常前进。 */
    void restore(long skuId, int quantity, Instant now);

    /**
     * 批量原子回补多个规格的库存，按 SKU ID 升序加锁以保持与扣减一致的锁顺序。
     * 不限量的规格保留 NULL，更新时间与并发控制版本照常前进。
     */
    default void restoreAll(List<StockDeduction> restorations, Instant now) {
        if (restorations == null || restorations.isEmpty()) return;
        for (StockDeduction restoration : restorations) {
            restore(restoration.skuId(), restoration.quantity(), now);
        }
    }

    /** 单条批量扣减/回补项。 */
    record StockDeduction(long skuId, int quantity) { }
}
