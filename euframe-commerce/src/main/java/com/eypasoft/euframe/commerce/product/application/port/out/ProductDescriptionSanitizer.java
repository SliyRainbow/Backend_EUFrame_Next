package com.eypasoft.euframe.commerce.product.application.port.out;

import java.util.Set;

/** 商品图文详情的净化边界；实现负责 HTML 白名单与站内插图识别。 */
public interface ProductDescriptionSanitizer {
    SanitizedDescription sanitize(String html);

    record SanitizedDescription(String html, Set<Long> imageAssetIds) {
        public SanitizedDescription { imageAssetIds = Set.copyOf(imageAssetIds); }
    }
}
