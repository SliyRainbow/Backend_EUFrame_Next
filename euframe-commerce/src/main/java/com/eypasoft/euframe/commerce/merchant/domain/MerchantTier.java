package com.eypasoft.euframe.commerce.merchant.domain;

import java.math.BigDecimal;

/**
 * 店铺的抽成分级（{@code commerce.merchant_tier}）。平台按分级对现金成交抽成；积分付款不抽成。
 *
 * @param commissionRate 抽成比例，0 ≤ rate < 1（{@code ck_merchant_tier_rate}）
 */
public record MerchantTier(String code, String displayName, BigDecimal commissionRate, String description) {
}
