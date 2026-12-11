package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.ProductStatus;

import java.time.Instant;
import java.util.List;

/**
 * 商品的只读投影，供后台、商户后台与店面共用。
 *
 * <p>刻意不是聚合本身：聚合带着状态迁移方法，暴露出去等于把「谁能改这件商品」
 * 的答案交给调用方。要改只能走 {@link AdministerProductUseCase} 或商户侧用例。</p>
 *
 * <p>{@code reviewerUserId} 只应下发给管理后台——透给商户等于把内部处置
 * 变成可针对个人的对象。过滤由 Web 层的响应 DTO 负责（与入驻申请同一约定）。</p>
 */
public record ProductView(
        long id,
        long merchantId,
        Long categoryId,
        String title,
        String subtitle,
        String description,
        String coverUrl,
        String videoUrl,
        ProductStatus status,
        Long reviewerUserId,
        String reviewNote,
        Instant reviewedAt,
        Instant listedAt,
        List<ProductSkuView> skus,
        /* 图册与参数用平铺的只读类型，而不是领域的 ProductMedia：本模块是契约，
           被 admin 等模块引用，不该把 commerce 的领域类型拖过去。 */
        List<String> imageUrls,
        List<ProductAttributeView> attributes
) {
    public ProductView(
            long id,
            long merchantId,
            Long categoryId,
            String title,
            String subtitle,
            String description,
            String coverUrl,
            ProductStatus status,
            Long reviewerUserId,
            String reviewNote,
            Instant reviewedAt,
            Instant listedAt,
            List<ProductSkuView> skus,
            List<String> imageUrls,
            List<ProductAttributeView> attributes
    ) {
        this(id, merchantId, categoryId, title, subtitle, description, coverUrl, null,
                status, reviewerUserId, reviewNote, reviewedAt, listedAt, skus, imageUrls, attributes);
    }

    public ProductView {
        skus = List.copyOf(skus == null ? List.of() : skus);
        imageUrls = List.copyOf(imageUrls == null ? List.of() : imageUrls);
        attributes = List.copyOf(attributes == null ? List.of() : attributes);
    }

    /** 一行商品参数，如「尺寸 / 40×80cm」。顺序即展示顺序。 */
    public record ProductAttributeView(String name, String value) {
    }
}
