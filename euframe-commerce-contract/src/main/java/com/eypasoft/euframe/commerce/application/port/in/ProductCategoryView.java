package com.eypasoft.euframe.commerce.application.port.in;

/**
 * 商品分类的只读投影，供管理后台的分类管理使用。
 *
 * <p>刻意不是聚合本身：聚合带着状态迁移方法，暴露出去等于把「谁能改这个分类」
 * 的答案交给调用方。要改只能走 {@link AdministerProductCategoryUseCase}。</p>
 *
 * <p>与店面的分类响应不同，这里带上 {@code position} 与 {@code active}——
 * 后台管理的就是排序与启停，店面响应则刻意不下发这两个内部字段。</p>
 */
public record ProductCategoryView(
        long id,
        Long parentId,
        String slug,
        String displayName,
        String description,
        int position,
        boolean active
) {
}
