package com.eypasoft.euframe.commerce.product.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.application.port.in.ProductSkuView;
import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.product.application.StorefrontProductView;
import com.eypasoft.euframe.commerce.product.domain.FlashSale;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * 店面商品的 HTTP 响应体。
 *
 * <p>与商户/后台的 {@link ProductResponse} 分开，不是重复：买家看到的字段集合本来就不同——
 * 没有任何审核痕迹（谁处置的、为什么、什么时候），停用规格不下发，
 * 另外多了卖家名与"起售价"这种纯展示派生值。把三种视角挤进一个 DTO，
 * 迟早有一个字段在错误的场合被下发出去。</p>
 *
 * @param merchantName  卖家展示名，商户查不到时为 null
 * @param merchantAvatarUrl 店铺头像（店铺自己设的，否则店主头像）；都没有时为 null，由展示层画首字头像
 * @param minPriceAmount 最低现金价；没有任何规格支持现金时为 null
 * @param minPricePoints 最低积分价；没有任何规格支持积分时为 null
 * @param originalAmount 起售那条规格的原价（划线价）；没设或不高于现价时为 null
 * @param skuCount       在售规格数，卡片用来提示"多规格可选"
 * @param soldOut        全部规格都没货
 * @param imageUrls      详情页图册，按商户设定的顺序；列表响应里恒为空
 * @param attributes     商品参数（尺寸/材质…），按顺序成表展示；列表响应里恒为空
 * @param flashSale      此刻生效的限时折扣（价格已按它算好）；没有为 null。卡片显示角标，详情页显示倒计时
 */
public record StorefrontProductResponse(
        long id,
        Long categoryId,
        String title,
        String subtitle,
        String description,
        String coverUrl,
        Instant listedAt,
        long merchantId,
        String merchantName,
        String merchantAvatarUrl,
        BigDecimal minPriceAmount,
        Long minPricePoints,
        BigDecimal originalAmount,
        int skuCount,
        boolean soldOut,
        List<ProductSkuResponse> skus,
        List<String> imageUrls,
        List<ProductAttributeResponse> attributes,
        FlashSaleResponse flashSale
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
                product.listedAt(),
                product.merchantId(),
                view.merchantName(),
                view.merchantAvatarUrl(),
                minAmount(sellable),
                minPoints(sellable),
                originalOfCheapest(sellable),
                sellable.size(),
                sellable.stream().noneMatch(StorefrontProductResponse::inStock),
                sellable.stream().map(ProductSkuResponse::of).toList(),
                product.imageUrls(),
                product.attributes().stream()
                        .map(a -> new ProductAttributeResponse(a.name(), a.value())).toList(),
                FlashSaleResponse.of(view.flashSale()));
    }

    /**
     * 列表页只需要一张卡片所需的字段，因此不带规格明细、图册与参数。
     *
     * <p>一页二十件商品、每件若干规格若干张图，把明细全塞进列表响应是几倍的传输量，
     * 而卡片上只显示封面与一个"起售价"。</p>
     */
    public StorefrontProductResponse withoutSkus() {
        return new StorefrontProductResponse(id, categoryId, title, subtitle, description,
                coverUrl, listedAt, merchantId, merchantName, merchantAvatarUrl, minPriceAmount, minPricePoints,
                originalAmount, skuCount, soldOut, List.of(), List.of(), List.of(), flashSale);
    }

    /** 一行商品参数。 */
    public record ProductAttributeResponse(String name, String value) {
    }

    /** 限时折扣：打几折（0.85 即 8.5 折）、到什么时候。 */
    public record FlashSaleResponse(BigDecimal rate, Instant endsAt) {
        static FlashSaleResponse of(FlashSale sale) {
            return sale == null ? null : new FlashSaleResponse(sale.rate(), sale.endsAt());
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

    /**
     * 划线价：取<strong>起售价那一档</strong>的原价，而不是所有规格原价的最大值。
     *
     * <p>卡片上现价显示的是 {@link #minAmount}，划线价必须与它同属一档，
     * 否则「¥20 划掉 ¥88」可能是拿最便宜规格的现价配最贵规格的原价，凑出一个
     * 谁也买不到的折扣——那是虚假标价，不是展示技巧。</p>
     *
     * <p>同价的规格可能不止一条（两款都卖 ¥39，只有一款是从 ¥49 降下来的），
     * 这时取其中最高的原价：口径与 {@code minPriceAmount} 的"起"一致——
     * 确实存在一条能以 ¥39 买到、且原价 ¥49 的规格。按列表顺序取第一条则更糟，
     * 那会让角标取决于商户怎么排规格，同样的价目能出两种结果。</p>
     *
     * <p>原价不高于现价时返回 null：等价或更低的划线价没有信息量，
     * 画出来只会让人以为在打折。</p>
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
