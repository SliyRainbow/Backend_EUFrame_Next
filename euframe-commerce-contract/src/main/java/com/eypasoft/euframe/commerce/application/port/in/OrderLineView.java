package com.eypasoft.euframe.commerce.application.port.in;

import java.math.BigDecimal;

/**
 * 订单行的只读投影。成交快照——商品事后改价、改名、删除都不影响这里。
 *
 * @param productId   溯源引用；商品被删后为 null
 * @param skuId       溯源引用；规格被删后为 null
 */
public record OrderLineView(
        long id,
        Long productId,
        Long skuId,
        String productTitle,
        String skuName,
        BigDecimal unitPriceAmount,
        Long unitPricePoints,
        int quantity,
        BigDecimal lineTotalAmount,
        long lineTotalPoints
) {
}
