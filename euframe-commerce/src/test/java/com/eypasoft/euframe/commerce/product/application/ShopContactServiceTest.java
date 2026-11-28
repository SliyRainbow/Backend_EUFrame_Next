package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.merchant.application.StorefrontShopService;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShopContactServiceTest {
    private final MerchantStorageStub merchants = new MerchantStorageStub(11, 21);
    private final InMemoryProducts products = new InMemoryProducts();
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
        service = new ShopContactService(shops, products);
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
