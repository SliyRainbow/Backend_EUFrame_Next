package com.eypasoft.euframe.commerce.product.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.application.port.in.ProductSkuView;
import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.application.port.in.ProductView.ProductAttributeView;
import com.eypasoft.euframe.commerce.domain.ProductStatus;

import java.time.Instant;
import java.util.List;

/**
 * 商户和管理员的商品响应，通过独立工厂控制审核信息的披露范围。
 *
 * <p>商户可见处置理由，审核人标识仅向管理员提供；买家视图使用 {@link StorefrontProductResponse}。
 * 编辑响应包含完整图册与参数，供整体替换的写入接口回传。</p>
 */
public record ProductResponse(
        long id,
        long merchantId,
        Long categoryId,
        String title,
        String subtitle,
        String description,
        String coverUrl,
        String videoUrl,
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
                view.subtitle(), view.description(), view.coverUrl(), view.videoUrl(),
                view.status(), view.reviewNote(), view.reviewedAt(), view.listedAt(),
                skus.stream().map(ProductSkuResponse::of).toList(), view.imageUrls(), view.attributes(),
                reviewerUserId);
    }
}
