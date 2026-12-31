package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.merchant.application.StorefrontShopService;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.order.application.OrderContactLookupService;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShopContactServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-20T00:00:00Z");

    private final MerchantStorageStub merchants = new MerchantStorageStub(11, 21);
    private final InMemoryProducts products = new InMemoryProducts();
    private final InMemoryOrders orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));
    private final IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
    private final RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
    private StorefrontShopService shops;
    private ShopContactService service;

    @BeforeEach
    void setUp() {
        when(settings.mallEnabled()).thenReturn(true);
        when(accounts.findById(21L)).thenReturn(Optional.of(new IdentityAccountView(21L, "owner", "店主", null,
                null, "USER", 1, 0L, 1)));
        shops = new StorefrontShopService(new MerchantDirectory(merchants, accounts), accounts, settings);
        service = new ShopContactService(shops, products, new OrderContactLookupService(orders));
    }

    @Test
    void exposesOnlyPublicShopFieldsAndResolvesTheOwnerAsContact() {
        var shop = shops.get(11);
        assertThat(shop.id()).isEqualTo("11");
        assertThat(shop.displayName()).isEqualTo(MerchantStorageStub.DISPLAY_NAME);
        var contact = service.contact(31L, 11, null);
        assertThat(contact.userId()).isEqualTo("21");
        assertThat(contact.displayName()).isEqualTo("店主");
        assertThat(contact.product()).isNull();
        assertThat(contact.order()).isNull();
        assertThat(contact.shop()).isEqualTo(shop);
    }

    @Test
    void contactUsesTheVerifiedProductAndRejectsCrossShopAndUnpublishedProducts() {
        seed(101, 11, ProductStatus.LISTED);
        seed(102, 12, ProductStatus.LISTED);
        seed(103, 11, ProductStatus.DRAFT);
        assertThat(service.contact(31L, 11, 101L).product().id()).isEqualTo("101");
        for (long productId : List.of(102L, 103L, 404L)) {
            assertThatThrownBy(() -> service.contact(31L, 11, productId))
                    .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(404));
        }
    }

    @Test
    void contactResolvesVerifiedOrderEvenWhenProductIsDelistedAndSummarizesMultiLineOrders() {
        seed(201, 11, ProductStatus.DELISTED);
        var singleLineOrder = orders.save(OrderTestFixtures.pendingOrder(
                "ORD202611200001", 31L, 11L,
                List.of(OrderLine.of(201L, 301L, "已下架限定周边", "标准版",
                        "https://cdn.example/order-cover.png", new BigDecimal("88.00"), null, 1)),
                null, NOW));
        var multiLineOrder = orders.save(OrderTestFixtures.pendingOrder(
                "ORD202611200002", 31L, 11L,
                List.of(
                        OrderLine.of(201L, 301L, "星尘立牌", "A款", null, new BigDecimal("45.00"), null, 1),
                        OrderLine.of(202L, 302L, "星尘徽章", "B款",
                                "https://cdn.example/badge.png", new BigDecimal("25.00"), null, 2)),
                null, NOW));

        var singleContact = service.contact(31L, 11, null, singleLineOrder.id());
        assertThat(singleContact.product()).isNull();
        assertThat(singleContact.order()).isEqualTo(new ShopContactService.ContactOrder(
                Long.toString(singleLineOrder.id()),
                "ORD202611200001",
                OrderStatus.PENDING_PAYMENT,
                "https://cdn.example/order-cover.png",
                "已下架限定周边"));

        var multiContact = service.contact(31L, 11, null, multiLineOrder.id());
        assertThat(multiContact.order()).isEqualTo(new ShopContactService.ContactOrder(
                Long.toString(multiLineOrder.id()),
                "ORD202611200002",
                OrderStatus.PENDING_PAYMENT,
                "https://cdn.example/badge.png",
                "星尘立牌 等 2 件商品"));
    }

    @Test
    void contactRejectsMissingOtherBuyerOrOtherMerchantOrdersWith404() {
        var buyerOrder = orders.save(OrderTestFixtures.pendingOrder(
                "ORD202611200003", 31L, 11L,
                List.of(OrderLine.of(201L, 301L, "测试商品", "默认", null, new BigDecimal("30.00"), null, 1)),
                null, NOW));
        var otherMerchantOrder = orders.save(OrderTestFixtures.pendingOrder(
                "ORD202611200004", 31L, 12L,
                List.of(OrderLine.of(202L, 302L, "别家商品", "默认", null, new BigDecimal("30.00"), null, 1)),
                null, NOW));

        assertThatThrownBy(() -> service.contact(31L, 11, null, 9999L))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getMessageKey()).isEqualTo("commerce.order.not_found");
                });
        assertThatThrownBy(() -> service.contact(99L, 11, null, buyerOrder.id()))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getMessageKey()).isEqualTo("commerce.order.not_found");
                });
        assertThatThrownBy(() -> service.contact(31L, 11, null, otherMerchantOrder.id()))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getMessageKey()).isEqualTo("commerce.order.not_found");
                });
    }

    @Test
    void suspendedClosedAndMissingShopsAreNotPublic() {
        merchants.withShop(12, 22, MerchantStatus.SUSPENDED).withShop(13, 23, MerchantStatus.CLOSED);
        for (long merchantId : List.of(12L, 13L, 404L)) {
            assertThatThrownBy(() -> shops.get(merchantId)).isInstanceOfSatisfying(BusinessException.class,
                    e -> assertThat(e.getStatus()).isEqualTo(404));
            assertThatThrownBy(() -> service.contact(31L, merchantId, null)).isInstanceOfSatisfying(BusinessException.class,
                    e -> assertThat(e.getStatus()).isEqualTo(404));
        }
    }

    @Test
    void requiresAuthenticationAnOpenMallAndAnActiveSupportAccount() {
        assertThatThrownBy(() -> service.contact(null, 11, null)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getStatus()).isEqualTo(401));
        when(accounts.findById(21L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.contact(31L, 11, null)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getStatus()).isEqualTo(409));
        when(accounts.findById(21L)).thenReturn(Optional.of(new IdentityAccountView(21L, "owner", "店主", null,
                null, "USER", 0, 0L, 1)));
        assertThatThrownBy(() -> service.contact(31L, 11, null)).isInstanceOf(BusinessException.class);
        when(settings.mallEnabled()).thenReturn(false);
        assertThatThrownBy(() -> shops.get(11)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getStatus()).isEqualTo(403));
    }

    private void seed(long id, long merchantId, ProductStatus status) {
        products.seed(Product.rehydrate(id, merchantId, new ProductListing("测试商品", null, null, null, null),
                ProductMedia.empty(), status, null, null, null, Instant.parse("2026-11-20T00:00:00Z"), List.of()));
    }
}
