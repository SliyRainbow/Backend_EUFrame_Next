package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.application.port.in.ProductSkuView;
import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;

/**
 * 商品聚合到查询投影的统一转换。
 *
 * <p>商户及管理员编辑使用原价投影 {@link #of(Product)}；
 * 店面通过 {@link #of(Product, ProductDiscount)} 计算当前有效售价。</p>
 */
final class ProductViews {

    private ProductViews() {
    }

    /** 原价：商户与管理侧。 */
    static ProductView of(Product product) {
        return of(product, null);
    }

    /** 店面：规格按此刻的有效价（有生效的限时折扣就是折后价，折前价成为划线价）。 */
    static ProductView of(Product product, ProductDiscount activeSale) {
        return new ProductView(
                product.id(),
                product.merchantId(),
                product.listing().categoryId(),
                product.listing().title(),
                product.listing().subtitle(),
                product.listing().description(),
                product.listing().coverUrl(),
                product.media().videoUrl(),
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

    private static ProductSkuView of(ProductSku sku, ProductDiscount activeSale) {
        SkuPricing pricing = ProductDiscountService.effectivePricing(sku, activeSale);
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
                sku.imageUrl(),
                sku.pricing().amount(),
                sku.pricing().points());
    }
}
