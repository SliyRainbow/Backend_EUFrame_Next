package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.Locale;

/**
 * 店面筛选使用的货币口径。
 *
 * <p>现金余额与积分之间没有汇率，筛选与价格排序必须明确落到同一种货币上，
 * 不能把人民币金额和积分数值混在一起比较。</p>
 */
public enum StorefrontCurrency {

    /** 现金定价（{@code price_amount}）。 */
    CASH,

    /** 积分定价（{@code price_points}）。 */
    POINTS;

    /**
     * 解析请求中的货币筛选值；为 null 或空白时视为未指定。
     */
    public static StorefrontCurrency parse(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        try {
            return StorefrontCurrency.valueOf(trimmed.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, "commerce.storefront.invalid_currency_type", "货币类型无效");
        }
    }
}
