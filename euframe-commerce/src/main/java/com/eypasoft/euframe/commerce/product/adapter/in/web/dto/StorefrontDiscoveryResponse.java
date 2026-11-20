package com.eypasoft.euframe.commerce.product.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.product.application.StorefrontDiscoveryView;
import com.eypasoft.euframe.commerce.product.application.StorefrontProductView;
import java.util.List;

/** 导购仅传输商品卡所需字段，不包含正文、规格明细与图册。 */
public record StorefrontDiscoveryResponse(List<StorefrontProductResponse> arrivals,
                                          List<StorefrontProductResponse> promotions,
                                          List<DepartmentResponse> departments) {
    public static StorefrontDiscoveryResponse of(StorefrontDiscoveryView view) {
        return new StorefrontDiscoveryResponse(cards(view.arrivals()), cards(view.promotions()),
                view.departments().stream().map(department -> new DepartmentResponse(
                        ProductCategoryResponse.of(department.category()), cards(department.products()))).toList());
    }

    private static List<StorefrontProductResponse> cards(List<StorefrontProductView> products) {
        return products.stream().map(product -> StorefrontProductResponse.of(product).withoutSkus()).toList();
    }

    public record DepartmentResponse(ProductCategoryResponse category, List<StorefrontProductResponse> products) { }
}
