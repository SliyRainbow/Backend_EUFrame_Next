package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.FlashSaleStoragePort;
import com.eypasoft.euframe.commerce.product.domain.FlashSale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** 限时折扣存储端口的 JPA 实现。职责只有实体与领域互转。 */
@Component
class JpaFlashSaleStorageAdapter implements FlashSaleStoragePort {

    private final ProductFlashSaleRepository sales;
    private final Clock clock;

    @Autowired
    JpaFlashSaleStorageAdapter(ProductFlashSaleRepository sales) {
        this(sales, Clock.systemUTC());
    }

    JpaFlashSaleStorageAdapter(ProductFlashSaleRepository sales, Clock clock) {
        this.sales = sales;
        this.clock = clock;
    }

    @Override
    public Optional<FlashSale> findByProduct(long productId) {
        return sales.findById(productId).map(JpaFlashSaleStorageAdapter::toDomain);
    }

    @Override
    public Map<Long, FlashSale> findActiveByProducts(Collection<Long> productIds, Instant now) {
        if (productIds.isEmpty()) return Map.of();
        return sales.findActive(productIds.stream().distinct().toList(), now).stream()
                .collect(Collectors.toMap(ProductFlashSaleEntity::getProductId, JpaFlashSaleStorageAdapter::toDomain));
    }

    @Override
    public FlashSale save(FlashSale sale) {
        ProductFlashSaleEntity entity = sales.findById(sale.productId())
                .orElseGet(() -> new ProductFlashSaleEntity(sale.productId()));
        entity.apply(sale.rate(), sale.startsAt(), sale.endsAt(), clock.instant());
        return toDomain(sales.save(entity));
    }

    @Override
    public void deleteByProduct(long productId) {
        sales.deleteById(productId);
    }

    private static FlashSale toDomain(ProductFlashSaleEntity entity) {
        return new FlashSale(entity.getProductId(), entity.getDiscountRate(), entity.getStartsAt(), entity.getEndsAt());
    }
}
