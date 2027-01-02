package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.StockPort;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** 库存原子扣减/回补端口的 JPA 实现。只做端口方法到仓储的转发。 */
@Component
class JpaStockAdapter implements StockPort {

    private final ProductSkuRepository skus;

    JpaStockAdapter(ProductSkuRepository skus) {
        this.skus = skus;
    }

    @Override
    public boolean deduct(long skuId, int quantity, Instant now) {
        return skus.deductStock(skuId, quantity, now) > 0;
    }

    @Override
    public Set<Long> deductAll(List<StockDeduction> deductions, Instant now) {
        if (deductions == null || deductions.isEmpty()) return Set.of();
        List<StockDeduction> sorted = deductions.stream()
                .sorted(Comparator.comparingLong(StockDeduction::skuId))
                .toList();
        int size = sorted.size();
        Long[] skuIds = new Long[size];
        Integer[] quantities = new Integer[size];
        for (int i = 0; i < size; i++) {
            StockDeduction deduction = sorted.get(i);
            skuIds[i] = deduction.skuId();
            quantities[i] = deduction.quantity();
        }
        return Set.copyOf(skus.deductAll(skuIds, quantities, now));
    }

    @Override
    public void restore(long skuId, int quantity, Instant now) {
        skus.restoreStock(skuId, quantity, now);
    }
}
