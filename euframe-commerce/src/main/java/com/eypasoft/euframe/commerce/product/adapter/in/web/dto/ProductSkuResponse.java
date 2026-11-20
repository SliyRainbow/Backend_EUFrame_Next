package com.eypasoft.euframe.commerce.product.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.application.port.in.ProductSkuView;

import java.math.BigDecimal;

/**
 * 规格的 HTTP 响应体。
 *
 * <p>{@code acceptsMoney} / {@code acceptsPoints} 是算出来下发的，而不是让前端再判一次
 * "价格是不是 null"：支付方式的判定规则只该有一处，前端各页面各判一遍必然分叉。</p>
 *
 * @param stockQuantity 库存；只有早先建的不限量规格为 null
 */
public record ProductSkuResponse(
        long id,
        String skuCode,
        String displayName,
        BigDecimal priceAmount,
        Long pricePoints,
        BigDecimal originalAmount,
        Integer stockQuantity,
        int position,
        boolean active,
        boolean acceptsMoney,
        boolean acceptsPoints,
        String imageUrl,
        BigDecimal regularPriceAmount,
        Long regularPricePoints
) {
    public static ProductSkuResponse of(ProductSkuView view) {
        return new ProductSkuResponse(
                view.id(), view.skuCode(), view.displayName(), view.priceAmount(), view.pricePoints(),
                view.originalAmount(), view.stockQuantity(),
                view.position(), view.active(), view.acceptsMoney(), view.acceptsPoints(),
                view.imageUrl(), view.regularPriceAmount(), view.regularPricePoints());
    }
}
