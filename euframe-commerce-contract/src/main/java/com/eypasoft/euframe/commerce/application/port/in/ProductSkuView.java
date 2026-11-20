package com.eypasoft.euframe.commerce.application.port.in;

import java.math.BigDecimal;

/**
 * 规格的只读投影。
 *
 * @param priceAmount    现金价，为 null 表示不支持现金购买
 * @param pricePoints    积分价，为 null 表示不支持积分购买
 * @param originalAmount 划线价，可空
 * @param regularPriceAmount 应用商品折扣前的现金单价，不使用商户填写的划线价
 * @param regularPricePoints 应用商品折扣前的积分单价
 * @param stockQuantity  库存；为 null 的只有早先建的不限量规格，新建与调库存都必须给数量
 * @param imageUrl       规格图，可空；买家选规格时展示
 */
public record ProductSkuView(
        long id,
        String skuCode,
        String displayName,
        BigDecimal priceAmount,
        Long pricePoints,
        BigDecimal originalAmount,
        Integer stockQuantity,
        int position,
        boolean active,
        String imageUrl,
        BigDecimal regularPriceAmount,
        Long regularPricePoints
) {
    /** 支持哪些支付方式，恰好等于哪些价格非空——不另设枚举，避免自相矛盾。 */
    public boolean acceptsMoney() {
        return priceAmount != null;
    }

    public boolean acceptsPoints() {
        return pricePoints != null;
    }
}
