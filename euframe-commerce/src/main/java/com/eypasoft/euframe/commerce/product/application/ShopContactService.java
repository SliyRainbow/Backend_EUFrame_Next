package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.merchant.application.StorefrontShopService;
import com.eypasoft.euframe.commerce.product.application.port.out.ContactOrderLookupPort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/** 将店铺接待账号与在售商品或买家订单组合为咨询上下文，不参与消息投递。 */
@Service
public class ShopContactService {
    private final StorefrontShopService shops;
    private final ProductPersistencePort products;
    private final ContactOrderLookupPort orders;

    public ShopContactService(StorefrontShopService shops, ProductPersistencePort products,
                              ContactOrderLookupPort orders) {
        this.shops = shops;
        this.products = products;
        this.orders = orders;
    }

    @Transactional(readOnly = true)
    public ContactView contact(Long actorId, long merchantId, Long productId) {
        return contact(actorId, merchantId, productId, null);
    }

    @Transactional(readOnly = true)
    public ContactView contact(Long actorId, long merchantId, Long productId, Long orderId) {
        var account = shops.contact(actorId, merchantId);
        ContactProduct product = productId == null ? null : products.findById(productId)
                .filter(candidate -> candidate.merchantId() == merchantId && candidate.status().isPurchasable())
                .map(candidate -> new ContactProduct(Long.toString(candidate.id()), candidate.listing().title(),
                        candidate.listing().coverUrl()))
                .orElseThrow(() -> new BusinessException(404, "commerce.product.not_found", "商品不存在"));
        ContactOrder order = orderId == null ? null : orders.findById(orderId)
                .filter(candidate -> Objects.equals(actorId, candidate.buyerUserId())
                        && candidate.merchantId() == merchantId)
                .map(candidate -> new ContactOrder(Long.toString(candidate.id()), candidate.orderNo(),
                        candidate.status(), candidate.coverUrl(), candidate.summaryTitle()))
                .orElseThrow(() -> new BusinessException(404, "commerce.order.not_found", "订单不存在"));
        return new ContactView(account.shop(), account.userId(), account.displayName(), account.avatarUrl(),
                product, order);
    }

    public record ContactProduct(String id, String title, String coverUrl) { }

    public record ContactOrder(String id, String orderNo, OrderStatus status, String coverUrl, String summaryTitle) { }

    public record ContactView(StorefrontShopService.ShopView shop, String userId, String displayName,
                              String avatarUrl, ContactProduct product, ContactOrder order) {
        public ContactView(StorefrontShopService.ShopView shop, String userId, String displayName,
                           String avatarUrl, ContactProduct product) {
            this(shop, userId, displayName, avatarUrl, product, null);
        }
    }
}
