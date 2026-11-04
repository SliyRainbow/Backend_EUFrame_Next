package com.eypasoft.euframe.commerce.product.application;
import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.product.domain.FlashSale;

/**
 * 店面视角的商品：商品本体 + 卖家名片。
 *
 * <p>用组合而不是把 {@link ProductView} 的十五个字段再抄一遍：抄一遍就意味着每次
 * 商品加字段都要记得同步两处，而"忘了同步"在编译期是发现不了的。</p>
 *
 * @param seller    卖家名片；商户已被删或查不到时为 null，由展示层兜底
 * @param flashSale 此刻生效的限时折扣（{@code product} 的规格已按它定价）；没有为 null
 */
public record StorefrontProductView(ProductView product, MerchantSummary seller, FlashSale flashSale) {

    public String merchantName() {
        return seller == null ? null : seller.displayName();
    }

    public String merchantAvatarUrl() {
        return seller == null ? null : seller.avatarUrl();
    }
}
