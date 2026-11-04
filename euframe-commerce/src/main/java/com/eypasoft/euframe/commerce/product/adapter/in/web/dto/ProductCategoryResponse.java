package com.eypasoft.euframe.commerce.product.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.product.domain.ProductCategory;

/**
 * 商品分类的 HTTP 响应体。
 *
 * <p>不下发 {@code position}：那是排序用的内部字段，接口已经按它排好序了，
 * 再交给前端只会诱使前端自己再排一遍。</p>
 */
public record ProductCategoryResponse(
        long id,
        Long parentId,
        String slug,
        String displayName,
        String description
) {
    public static ProductCategoryResponse of(ProductCategory category) {
        return new ProductCategoryResponse(category.id(), category.parentId(), category.slug(),
                category.displayName(), category.description());
    }
}
