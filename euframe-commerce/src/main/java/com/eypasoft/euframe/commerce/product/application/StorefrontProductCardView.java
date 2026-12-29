package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;

/**
 * 店面卡片视角的商品：轻量卡片投影 + 卖家名片 + 生效折扣。
 *
 * <p>用于商品列表与首页导购，省略正文、视频、图册、参数及停用规格。</p>
 *
 * @param product         轻量商品卡片投影（含在售规格定价）
 * @param seller          卖家名片；商户查不到时为 null，由展示层兜底
 * @param productDiscount 此刻生效的商品折扣；无活动时为 null
 */
public record StorefrontProductCardView(
        ProductPersistencePort.ProductCard product,
        MerchantSummary seller,
        ProductDiscount productDiscount
) {

    public String merchantName() {
        return seller == null ? null : seller.displayName();
    }

    public String merchantAvatarUrl() {
        return seller == null ? null : seller.avatarUrl();
    }
}
