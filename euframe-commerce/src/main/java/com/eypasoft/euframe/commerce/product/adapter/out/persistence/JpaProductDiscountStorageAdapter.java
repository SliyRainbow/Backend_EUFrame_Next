package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductDiscountPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.data.domain.PageRequest;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** 商品折扣存储端口的 JPA 实现，负责实体与领域对象转换。 */
@Component
class JpaProductDiscountStorageAdapter implements ProductDiscountPersistencePort {

    private final ProductDiscountRepository sales;
    private final Clock clock;

    @Autowired
    JpaProductDiscountStorageAdapter(ProductDiscountRepository sales) {
        this(sales, Clock.systemUTC());
    }

    JpaProductDiscountStorageAdapter(ProductDiscountRepository sales, Clock clock) {
        this.sales = sales;
        this.clock = clock;
    }

    @Override
    public Optional<ProductDiscount> findByProduct(long productId) {
        return sales.findById(productId).map(JpaProductDiscountStorageAdapter::toDomain);
    }

    @Override
    public Map<Long, ProductDiscount> findActiveByProducts(Collection<Long> productIds, Instant now) {
        if (productIds.isEmpty()) return Map.of();
        return sales.findActive(productIds.stream().distinct().toList(), now).stream()
                .collect(Collectors.toMap(ProductDiscountEntity::getProductId, JpaProductDiscountStorageAdapter::toDomain));
    }

    @Override
    public List<ProductDiscount> findPromoted(Instant now, int limit) {
        if (limit <= 0) return List.of();
        return sales.findPromoted(now, PageRequest.of(0, limit)).stream()
                .map(JpaProductDiscountStorageAdapter::toDomain).toList();
    }

    @Override
    public ProductDiscount save(ProductDiscount sale) {
        ProductDiscountEntity entity = sales.findById(sale.productId())
                .orElseGet(() -> new ProductDiscountEntity(sale.productId()));
        entity.apply(sale.name(), sale.rate(), sale.startsAt(), sale.endsAt(), clock.instant());
        return toDomain(sales.save(entity));
    }

    @Override
    public void deleteByProduct(long productId) {
        sales.deleteById(productId);
    }

    private static ProductDiscount toDomain(ProductDiscountEntity entity) {
        return new ProductDiscount(entity.getProductId(), entity.getName(), entity.getDiscountRate(), entity.getStartsAt(), entity.getEndsAt());
    }
}
