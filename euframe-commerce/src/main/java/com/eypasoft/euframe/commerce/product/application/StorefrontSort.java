package com.eypasoft.euframe.commerce.product.application;

/**
 * 店面列表的排序方式。
 *
 * <p>默认按<strong>现金起价</strong>（在售规格的最低 {@code priceAmount}）排，
 * 纯积分商品（没有任何现金价的规格）在价格排序下一律沉底；
 * 当筛选条件指定 {@link StorefrontCurrency#POINTS} 时，改按在售规格的最低积分价（{@code pricePoints}）排序。
 * 现金与积分是两种货币，没有汇率，不会混在一起比大小。</p>
 */
public enum StorefrontSort {

    /** 最近上架的排在前面。 */
    LATEST,

    /** 按对应货币起价从低到高，无该货币定价的商品沉底。 */
    PRICE_ASC,

    /** 按对应货币起价从高到低，无该货币定价的商品沉底。 */
    PRICE_DESC,

    /** 按已支付/已履约订单的成交件数从高到低，同销量按收藏数与最新上架时间倒序。 */
    SALES_DESC,

    /** 按公开评价平均分从高到低，无评价商品沉底，同分按评价数与最新上架时间倒序。 */
    RATING_DESC
}
