package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.application.port.in.ProductSkuView;
import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.product.domain.FlashSale;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;

/**
 * 聚合到只读投影的转换。
 *
 * <p>抽出来放在一处，是因为商户侧与管理侧两个服务都要做同一件事——各写一遍迟早分叉，
 * 出现某一侧忘了带上新字段。</p>
 *
 * <p>商户与管理侧看原价（{@link #of(Product)}）——拿折后价当原价存回去，折扣一结束商品就永久降价了；
 * 店面看此刻的有效价（{@link #of(Product, FlashSale)}）。</p>
 */
final class ProductViews {

    private ProductViews() {
    }

    /** 原价：商户与管理侧。 */
    static ProductView of(Product product) {
        return of(product, null);
    }

    /** 店面：规格按此刻的有效价（有生效的限时折扣就是折后价，折前价成为划线价）。 */
    static ProductView of(Product product, FlashSale activeSale) {
        return new ProductView(
                product.id(),
                product.merchantId(),
                product.listing().categoryId(),
                product.listing().title(),
                product.listing().subtitle(),
                product.listing().description(),
                product.listing().coverUrl(),
                product.status(),
                product.reviewerUserId(),
                product.reviewNote(),
                product.reviewedAt(),
                product.listedAt(),
                product.skus().stream().map(sku -> of(sku, activeSale)).toList(),
                product.media().imageUrls(),
                product.media().attributes().stream()
                        .map(a -> new ProductView.ProductAttributeView(a.name(), a.value()))
                        .toList());
    }

    private static ProductSkuView of(ProductSku sku, FlashSale activeSale) {
        SkuPricing pricing = FlashSaleService.effectivePricing(sku, activeSale);
        return new ProductSkuView(
                sku.id(),
                sku.skuCode(),
                sku.displayName(),
                pricing.amount(),
                pricing.points(),
                pricing.originalAmount(),
                sku.stockQuantity(),
                sku.position(),
                sku.isActive(),
                sku.imageUrl());
    }
}
