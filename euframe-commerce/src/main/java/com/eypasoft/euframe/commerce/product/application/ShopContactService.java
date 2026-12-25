package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.merchant.application.StorefrontShopService;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 将店铺接待账号与在售商品组合为咨询上下文，不参与消息投递。 */
@Service
public class ShopContactService {
    private final StorefrontShopService shops;
    private final ProductPersistencePort products;

    public ShopContactService(StorefrontShopService shops, ProductPersistencePort products) {
        this.shops = shops;
        this.products = products;
    }

    @Transactional(readOnly = true)
    public ContactView contact(Long actorId, long merchantId, Long productId) {
        var account = shops.contact(actorId, merchantId);
        ContactProduct product = productId == null ? null : products.findById(productId)
                .filter(candidate -> candidate.merchantId() == merchantId && candidate.status().isPurchasable())
                .map(candidate -> new ContactProduct(Long.toString(candidate.id()), candidate.listing().title(),
                        candidate.listing().coverUrl()))
                .orElseThrow(() -> new BusinessException(404, "commerce.product.not_found", "商品不存在"));
        return new ContactView(account.shop(), account.userId(), account.displayName(), account.avatarUrl(), product);
    }

    public record ContactProduct(String id, String title, String coverUrl) { }
    public record ContactView(StorefrontShopService.ShopView shop, String userId, String displayName,
                              String avatarUrl, ContactProduct product) { }
}
