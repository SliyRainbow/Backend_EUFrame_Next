package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.product.adapter.out.sanitization.JsoupProductDescriptionSanitizer;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductDescriptionImages;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductImageAccessPort;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProductDescriptionServiceTest {
    private final InMemoryProducts products = new InMemoryProducts();
    private final ProductImageAccessPort access = mock(ProductImageAccessPort.class);
    private final ProductDescriptionImages images = mock(ProductDescriptionImages.class);
    private final RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
    private final MerchantProductService service = new MerchantProductService(products, new MerchantStorageStub(11, 21).workspace(),
            new InMemoryProductCategories(), settings, new ProductDescriptionService(new JsoupProductDescriptionSanitizer(), access, images));

    @Test
    void sanitizesBeforeSavingAndKeepsDescriptionImagesSeparateFromTheGallery() {
        var saved = service.createDraft(21, html("<p onclick=\"bad()\">说明</p><img src=\"/api/content/media-assets/42/content\">"), ProductMedia.empty());
        assertThat(saved.description()).doesNotContain("onclick");
        assertThat(saved.imageUrls()).isEmpty();
        verify(access).requireUsable(21, Set.of(42L), Set.of());
        verify(images).replace(saved.id(), Set.of(42L));
        service.editListing(saved.id(), 21, html("<p>只保留文字</p>"), ProductMedia.empty());
        verify(images).replace(saved.id(), Set.of());
    }

    @Test
    void rejectedImageDoesNotOverwriteExistingDescription() {
        var saved = service.createDraft(21, html("<p>1 &lt; 2<br>旧描述</p>"), ProductMedia.empty());
        doThrow(new BusinessException(403, "wrong owner")).when(access).requireUsable(21, Set.of(42L), Set.of());
        assertThatThrownBy(() -> service.editListing(saved.id(), 21, html("<img src=\"/api/content/media-assets/42/content\">"), ProductMedia.empty()))
                .isInstanceOf(BusinessException.class);
        assertThat(service.getMine(saved.id(), 21).description()).isEqualTo("<p>1 &lt; 2<br>旧描述</p>");
    }

    @Test
    void editingPublishedDescriptionFollowsTheExistingReviewRule() {
        var saved = service.createDraft(21, html("<p>介绍</p>"), ProductMedia.empty());
        service.saveSku(saved.id(), 21, new MerchantProductService.SkuCommand(null, null, "默认", java.math.BigDecimal.TEN, null, null, 3, 0, null));
        service.submitForListing(saved.id(), 21);
        when(settings.requireProductReview()).thenReturn(true);
        var edited = service.editListing(saved.id(), 21, html("<h2>新介绍</h2>"), ProductMedia.empty());
        assertThat(edited.status()).isEqualTo(ProductStatus.IN_REVIEW);
    }

    private ProductListing html(String html) { return new ProductListing("商品", null, html, null, null); }
}
