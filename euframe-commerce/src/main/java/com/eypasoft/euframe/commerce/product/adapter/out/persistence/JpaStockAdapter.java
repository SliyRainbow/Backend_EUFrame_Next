package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.StockPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;

/** 库存原子扣减/回补端口的 JPA 实现。只做端口方法到仓储的转发。 */
@Component
class JpaStockAdapter implements StockPort {

    private final ProductSkuRepository skus;
    private final Clock clock;

    @Autowired
    JpaStockAdapter(ProductSkuRepository skus) {
        this(skus, Clock.systemUTC());
    }

    JpaStockAdapter(ProductSkuRepository skus, Clock clock) {
        this.skus = skus;
        this.clock = clock;
    }

    @Override
    public boolean deduct(long skuId, int quantity, Instant now) {
        return skus.deductStock(skuId, quantity, now) > 0;
    }

    @Override
    public void restore(long skuId, int quantity, Instant now) {
        skus.restoreStock(skuId, quantity, now);
    }
}
