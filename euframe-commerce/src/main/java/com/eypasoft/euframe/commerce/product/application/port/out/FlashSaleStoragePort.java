package com.eypasoft.euframe.commerce.product.application.port.out;

import com.eypasoft.euframe.commerce.product.domain.FlashSale;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/** 限时折扣的持久化出站端口。一件商品至多一个。 */
public interface FlashSaleStoragePort {

    Optional<FlashSale> findByProduct(long productId);

    /** 一批商品此刻生效的折扣（按商品 id），一次查齐；没有折扣或不在时间窗里的不在结果里。 */
    Map<Long, FlashSale> findActiveByProducts(Collection<Long> productIds, Instant now);

    /** 新建或整份替换。 */
    FlashSale save(FlashSale sale);

    void deleteByProduct(long productId);
}
