package com.eypasoft.euframe.commerce.application.port.in;

import java.math.BigDecimal;

/**
 * 订单行的只读查询投影（成交快照）。
 *
 * @param productId       商品溯源标识；商品删除后为 {@code null}
 * @param skuId           规格溯源标识；规格删除后为 {@code null}
 * @param productTitle    成交时刻的商品标题快照
 * @param skuName         成交时刻的规格名称快照
 * @param imageUrl        成交时刻的商品或规格缩略图快照，可为 {@code null}
 * @param unitPriceAmount 现金成交单价，不支持现金计价时为 {@code null}
 * @param unitPricePoints 积分成交单价，不支持积分计价时为 {@code null}
 * @param quantity        购买数量
 * @param lineTotalAmount 现金行小计
 * @param lineTotalPoints 积分行小计
 */
public record OrderLineView(
        long id,
        Long productId,
        Long skuId,
        String productTitle,
        String skuName,
        String imageUrl,
        BigDecimal unitPriceAmount,
        Long unitPricePoints,
        int quantity,
        BigDecimal lineTotalAmount,
        long lineTotalPoints
) {
    public OrderLineView(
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
        this(id, productId, skuId, productTitle, skuName, null, unitPriceAmount, unitPricePoints,
                quantity, lineTotalAmount, lineTotalPoints);
    }
}
