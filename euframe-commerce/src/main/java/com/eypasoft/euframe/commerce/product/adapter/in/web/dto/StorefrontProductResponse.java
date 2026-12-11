package com.eypasoft.euframe.commerce.product.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.application.port.in.ProductSkuView;
import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.product.application.StorefrontProductView;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * 面向买家的商品响应，仅包含在售规格、卖家资料和展示派生值。
 *
 * <p>审核信息由 {@link ProductResponse} 按商户或管理员视角提供，不进入店面响应。</p>
 *
 * @param merchantName  卖家展示名，商户查不到时为 null
 * @param merchantAvatarUrl 店铺头像（店铺自己设的，否则店主头像）；都没有时为 null，由展示层画首字头像
 * @param minPriceAmount 最低现金价；没有任何规格支持现金时为 null
 * @param minPricePoints 最低积分价；没有任何规格支持积分时为 null
 * @param originalAmount 起售那条规格的原价（划线价）；没设或不高于现价时为 null
 * @param originalPoints 最低积分价对应规格的活动前价；没有活动或未减价时为 null
 * @param skuCount       在售规格数，卡片用来提示"多规格可选"
 * @param soldOut        全部规格都没货
 * @param videoUrl       详情页主图介绍视频地址；未设置或列表响应里为 null
 * @param imageUrls      详情页图册，按商户设定的顺序；列表响应里恒为空
 * @param attributes     商品参数（尺寸/材质…），按顺序成表展示；列表响应里恒为空
 * @param productDiscount 此刻生效的商品折扣，价格已计算；限时活动展示截止时间，长期活动的结束时间为空
 */
public record StorefrontProductResponse(
        long id,
        Long categoryId,
        String title,
        String subtitle,
        String description,
        String coverUrl,
        String videoUrl,
        Instant listedAt,
        long merchantId,
        String merchantName,
        String merchantAvatarUrl,
        BigDecimal minPriceAmount,
        Long minPricePoints,
        BigDecimal originalAmount,
        Long originalPoints,
        int skuCount,
        boolean soldOut,
        List<ProductSkuResponse> skus,
        List<String> imageUrls,
        List<ProductAttributeResponse> attributes,
        ProductDiscountResponse productDiscount
) {

    public static StorefrontProductResponse of(StorefrontProductView view) {
        ProductView product = view.product();
        // 停用规格对买家不存在：看见一条点不了的规格只会被当成故障
        List<ProductSkuView> sellable = product.skus().stream().filter(ProductSkuView::active).toList();
        return new StorefrontProductResponse(
                product.id(),
                product.categoryId(),
                product.title(),
                product.subtitle(),
                product.description(),
                product.coverUrl(),
                product.videoUrl(),
                product.listedAt(),
                product.merchantId(),
                view.merchantName(),
                view.merchantAvatarUrl(),
                minAmount(sellable),
                minPoints(sellable),
                originalOfCheapest(sellable),
                view.productDiscount() == null ? null : originalPointsOfCheapest(sellable),
                sellable.size(),
                sellable.stream().noneMatch(StorefrontProductResponse::inStock),
                sellable.stream().map(ProductSkuResponse::of).toList(),
                product.imageUrls(),
                product.attributes().stream()
                        .map(a -> new ProductAttributeResponse(a.name(), a.value())).toList(),
                ProductDiscountResponse.of(view.productDiscount()));
    }

    /**
     * 列表页只需要一张卡片所需的字段，因此不带规格明细、图册与参数。
     *
     * <p>一页二十件商品、每件若干规格若干张图，把明细全塞进列表响应是几倍的传输量，
     * 而卡片上只显示封面与一个"起售价"。</p>
     */
    public StorefrontProductResponse withoutSkus() {
        return new StorefrontProductResponse(id, categoryId, title, subtitle, null,
                coverUrl, null, listedAt, merchantId, merchantName, merchantAvatarUrl, minPriceAmount, minPricePoints,
                originalAmount, originalPoints, skuCount, soldOut, List.of(), List.of(), List.of(), productDiscount);
    }

    /** 一行商品参数。 */
    public record ProductAttributeResponse(String name, String value) {
    }

    /** 当前商品折扣；结束时间为空表示长期活动。 */
    public record ProductDiscountResponse(String name, BigDecimal rate, Instant endsAt) {
        static ProductDiscountResponse of(ProductDiscount sale) {
            return sale == null ? null : new ProductDiscountResponse(sale.name(), sale.rate(), sale.endsAt());
        }
    }

    private static boolean inStock(ProductSkuView sku) {
        return sku.stockQuantity() == null || sku.stockQuantity() > 0;
    }

    private static BigDecimal minAmount(List<ProductSkuView> skus) {
        return skus.stream().map(ProductSkuView::priceAmount).filter(java.util.Objects::nonNull)
                .min(Comparator.naturalOrder()).orElse(null);
    }

    private static Long minPoints(List<ProductSkuView> skus) {
        return skus.stream().map(ProductSkuView::pricePoints).filter(java.util.Objects::nonNull)
                .min(Comparator.naturalOrder()).orElse(null);
    }

    private static Long originalPointsOfCheapest(List<ProductSkuView> skus) {
        Long lowest = minPoints(skus);
        if (lowest == null) return null;
        return skus.stream().filter(sku -> lowest.equals(sku.pricePoints()))
                .map(ProductSkuView::regularPricePoints).filter(java.util.Objects::nonNull)
                .filter(original -> original > lowest).max(Comparator.naturalOrder()).orElse(null);
    }

    /**
     * 返回最低现金价格对应规格的有效划线价。
     *
     * <p>与 {@link #minAmount} 使用相同的价格档位；多条规格同价时取其最高原价，
     * 保证展示的折扣对应可购买的规格。原价不高于现价时返回 null。</p>
     */
    private static BigDecimal originalOfCheapest(List<ProductSkuView> skus) {
        BigDecimal lowest = minAmount(skus);
        if (lowest == null) return null;
        return skus.stream()
                // 纯积分规格没有现金价，拿它跟现金起售价比大小会直接 NPE
                .filter(sku -> sku.priceAmount() != null && lowest.compareTo(sku.priceAmount()) == 0)
                .map(ProductSkuView::originalAmount)
                .filter(java.util.Objects::nonNull)
                .filter(original -> original.compareTo(lowest) > 0)
                .max(Comparator.naturalOrder())
                .orElse(null);
    }
}
