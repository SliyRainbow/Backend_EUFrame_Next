package com.eypasoft.euframe.commerce.product.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.application.port.in.ProductSkuView;
import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.application.port.in.ProductView.ProductAttributeView;
import com.eypasoft.euframe.commerce.domain.ProductStatus;

import java.time.Instant;
import java.util.List;

/**
 * 商品的 HTTP 响应体。
 *
 * <p>两个工厂而不是一个：商户与管理员看到的<strong>不是同一份</strong>内容。
 * 这与入驻申请的 {@code MerchantApplicationResponse} 是同一条约定——
 * {@code reviewerUserId} 只给后台，透给商户等于把内部处置变成可针对个人的对象；
 * 处置理由则商户必须拿到，否则只能反复盲目重交。</p>
 *
 * <p>买家视角不在这里，见 {@link StorefrontProductResponse}：它的字段集合本就不同
 * （无审核痕迹、带卖家名与起售价），挤进同一个 DTO 迟早会有字段在错误的场合被下发。</p>
 *
 * <p>图册与参数必须带上：编辑接口对它们是整体替换，编辑表单要把现有的原样带回来——
 * 这里少了它们，商户「只改个标题」就会把图册和参数一并清空。</p>
 */
public record ProductResponse(
        long id,
        long merchantId,
        Long categoryId,
        String title,
        String subtitle,
        String description,
        String coverUrl,
        ProductStatus status,
        String reviewNote,
        Instant reviewedAt,
        Instant listedAt,
        List<ProductSkuResponse> skus,
        List<String> imageUrls,
        List<ProductAttributeView> attributes,
        Long reviewerUserId
) {

    /** 商户后台视角：看得到全部规格与处置理由，看不到是谁处置的。 */
    public static ProductResponse ofMerchant(ProductView view) {
        return from(view, view.skus(), null);
    }

    /** 管理后台视角：保留处置人，便于追责与交接。 */
    public static ProductResponse ofAdmin(ProductView view) {
        return from(view, view.skus(), view.reviewerUserId());
    }

    private static ProductResponse from(ProductView view, List<ProductSkuView> skus, Long reviewerUserId) {
        return new ProductResponse(
                view.id(), view.merchantId(), view.categoryId(), view.title(),
                view.subtitle(), view.description(), view.coverUrl(),
                view.status(), view.reviewNote(), view.reviewedAt(), view.listedAt(),
                skus.stream().map(ProductSkuResponse::of).toList(), view.imageUrls(), view.attributes(),
                reviewerUserId);
    }
}
