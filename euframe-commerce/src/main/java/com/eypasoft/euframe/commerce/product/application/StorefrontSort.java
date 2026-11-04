package com.eypasoft.euframe.commerce.product.application;

/**
 * 店面列表的排序方式。
 *
 * <p>价格排序只按<strong>现金起价</strong>（在售规格的最低 {@code priceAmount}）排：
 * 现金与积分是两种货币，没有汇率，混排等于拿「39.9 元」和「500 积分」比大小。
 * 纯积分商品（没有任何现金价的规格）在价格排序下一律沉底，而不是混在中间。</p>
 */
public enum StorefrontSort {

    /** 最近上架的排在前面。 */
    LATEST,

    /** 按现金起价从低到高，纯积分商品沉底。 */
    PRICE_ASC,

    /** 按现金起价从高到低，纯积分商品沉底。 */
    PRICE_DESC
}
