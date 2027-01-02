package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.product.application.port.out.StockPort;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 库存端口的内存替身。null 值 = 不限量（与真库的 NULL 同义）。
 * 内存里没有并发，语义对齐即可；原子性由 StockDeductionConcurrencyIntegrationTest 在真库上证。
 */
public final class InMemoryStock implements StockPort {

    private final Map<Long, Integer> stockBySku = new HashMap<>();
    private final List<List<StockDeduction>> restoreBatches = new ArrayList<>();

    public void setStock(long skuId, Integer stock) {
        stockBySku.put(skuId, stock);
    }

    public Integer stockOf(long skuId) {
        return stockBySku.get(skuId);
    }

    public List<List<StockDeduction>> restoreBatches() {
        return List.copyOf(restoreBatches);
    }

    @Override
    public boolean deduct(long skuId, int quantity, Instant now) {
        Integer current = stockBySku.get(skuId);
        if (current == null) return true;
        if (current < quantity) return false;
        stockBySku.put(skuId, current - quantity);
        return true;
    }

    @Override
    public void restore(long skuId, int quantity, Instant now) {
        Integer current = stockBySku.get(skuId);
        if (current == null) return;
        stockBySku.put(skuId, current + quantity);
    }

    @Override
    public void restoreAll(List<StockDeduction> restorations, Instant now) {
        if (restorations == null || restorations.isEmpty()) return;
        restoreBatches.add(List.copyOf(restorations));
        StockPort.super.restoreAll(restorations, now);
    }
}
