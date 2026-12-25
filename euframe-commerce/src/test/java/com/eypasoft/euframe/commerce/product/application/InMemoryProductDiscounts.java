package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductDiscountPersistencePort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/** 限时折扣的内存替身：一件商品一个；「此刻生效」与真库的查询同一口径——[开始, 结束)。 */
public final class InMemoryProductDiscounts implements ProductDiscountPersistencePort {

    private final Map<Long, ProductDiscount> sales = new HashMap<>();

    @Override
    public Optional<ProductDiscount> findByProduct(long productId) {
        return Optional.ofNullable(sales.get(productId));
    }

    @Override
    public Map<Long, ProductDiscount> findActiveByProducts(Collection<Long> productIds, Instant now) {
        return productIds.stream().distinct().map(sales::get).filter(Objects::nonNull)
                .filter(sale -> sale.activeAt(now))
                .collect(Collectors.toMap(ProductDiscount::productId, sale -> sale));
    }

    @Override
    public List<ProductDiscount> findPromoted(Instant now, int limit) {
        return sales.values().stream().filter(sale -> sale.activeAt(now))
                .sorted(Comparator.comparing(ProductDiscount::startsAt).thenComparingLong(ProductDiscount::productId).reversed())
                .limit(limit).toList();
    }

    @Override
    public ProductDiscount save(ProductDiscount sale) {
        sales.put(sale.productId(), sale);
        return sale;
    }

    @Override
    public void deleteByProduct(long productId) {
        sales.remove(productId);
    }

    /** 接在给定商品库与商户替身上的限时折扣服务，按 {@code clock} 判断「此刻」。 */
    public ProductDiscountService service(ProductPersistencePort products, MerchantStorageStub merchants, Clock clock) {
        return new ProductDiscountService(this, products, merchants.workspace(), clock);
    }
}
