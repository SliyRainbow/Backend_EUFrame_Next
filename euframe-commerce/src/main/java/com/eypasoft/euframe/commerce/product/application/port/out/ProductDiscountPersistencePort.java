package com.eypasoft.euframe.commerce.product.application.port.out;

import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 商品折扣的持久化出站端口，一件商品至多配置一项活动。 */
public interface ProductDiscountPersistencePort {

    Optional<ProductDiscount> findByProduct(long productId);

    /** 一批商品此刻生效的折扣（按商品 id），一次查齐；没有折扣或不在时间窗里的不在结果里。 */
    Map<Long, ProductDiscount> findActiveByProducts(Collection<Long> productIds, Instant now);

    /** 首页活动商品：营业店铺中在售且有可购买规格的有效折扣，按开始时间倒序，限制返回数量。 */
    List<ProductDiscount> findPromoted(Instant now, int limit);

    /** 新建或整份替换。 */
    ProductDiscount save(ProductDiscount sale);

    void deleteByProduct(long productId);
}
