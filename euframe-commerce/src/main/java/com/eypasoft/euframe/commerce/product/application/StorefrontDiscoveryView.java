package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.product.domain.ProductCategory;
import java.util.List;

/** 首页导购投影，与完整目录的筛选和分页独立。 */
public record StorefrontDiscoveryView(List<StorefrontProductCardView> arrivals,
                                      List<StorefrontProductCardView> promotions,
                                      List<Department> departments) {
    public StorefrontDiscoveryView {
        arrivals = List.copyOf(arrivals);
        promotions = List.copyOf(promotions);
        departments = List.copyOf(departments);
    }

    public record Department(ProductCategory category, List<StorefrontProductCardView> products) {
        public Department { products = List.copyOf(products); }
    }
}
