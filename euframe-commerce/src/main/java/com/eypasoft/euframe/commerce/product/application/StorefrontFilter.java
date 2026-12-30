package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 店面商品列表的货币、价格区间与库存筛选条件。
 *
 * <p>所有字段均为可选；当 {@code currencyType} 为 {@link StorefrontCurrency#POINTS} 时，
 * {@code minPrice}/{@code maxPrice} 与价格排序均按积分价口径执行，否则按现金价口径执行。</p>
 */
public record StorefrontFilter(
        StorefrontCurrency currencyType,
        BigDecimal minPrice,
        BigDecimal maxPrice,
        boolean inStockOnly
) {

    /** 无附加筛选条件的默认实例。 */
    public static final StorefrontFilter NONE = new StorefrontFilter(null, null, null, false);

    private static final BigDecimal MAX_LONG = BigDecimal.valueOf(Long.MAX_VALUE);

    public StorefrontFilter {
        if (minPrice != null && minPrice.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(400, "commerce.storefront.invalid_price_range", "最低价格不能小于 0");
        }
        if (maxPrice != null && maxPrice.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(400, "commerce.storefront.invalid_price_range", "最高价格不能小于 0");
        }
        if (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0) {
            throw new BusinessException(400, "commerce.storefront.invalid_price_range", "最低价格不能高于最高价格");
        }
    }

    /** 是否启用积分口径的价格比较与排序。 */
    public boolean isPointsPricing() {
        return currencyType == StorefrontCurrency.POINTS;
    }

    /** 是否包含任意需要落到在售规格子查询的筛选条件。 */
    public boolean hasSkuPredicates() {
        return currencyType != null || minPrice != null || maxPrice != null || inStockOnly;
    }

    /** 积分口径下最低价是否超出 {@code BIGINT} 上限（此时必然没有任何商品命中）。 */
    public boolean minPointsExceedsLongMax() {
        return isPointsPricing() && minPrice != null && minPrice.compareTo(MAX_LONG) > 0;
    }

    /** 积分口径下的最低整数积分边界（向上取整）；非积分口径或未指定时返回 null。 */
    public Long minPointsBound() {
        if (!isPointsPricing() || minPrice == null || minPrice.compareTo(MAX_LONG) > 0) return null;
        return minPrice.setScale(0, RoundingMode.CEILING).longValueExact();
    }

    /** 积分口径下的最高整数积分边界（向下取整）；非积分口径、未指定或超过 {@code Long.MAX_VALUE} 时返回 null。 */
    public Long maxPointsBound() {
        if (!isPointsPricing() || maxPrice == null || maxPrice.compareTo(MAX_LONG) > 0) return null;
        return maxPrice.setScale(0, RoundingMode.FLOOR).longValueExact();
    }
}
