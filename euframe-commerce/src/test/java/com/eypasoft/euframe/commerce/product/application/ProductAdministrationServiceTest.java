package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProductAdministrationServiceTest {

    private static final long MERCHANT = 11L;
    private static final long MERCHANT_OWNER = 21L;
    private static final long ADMIN = 3L;
    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");

    private InMemoryProducts products;
    private ProductAdministrationService service;

    @BeforeEach
    void setUp() {
        products = new InMemoryProducts();
        service = new ProductAdministrationService(products, new ProductDescriptionService(
                new com.eypasoft.euframe.commerce.product.adapter.out.sanitization.JsoupProductDescriptionSanitizer(),
                mock(com.eypasoft.euframe.commerce.product.application.port.out.ProductImageAccessPort.class),
                mock(com.eypasoft.euframe.commerce.product.application.port.out.ProductDescriptionImages.class)), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    /** 直接落一件在售商品。id 显式给正数——rehydrate 只还原已落库的事实，不接受占位 id。 */
    private Product seedListed() {
        return products.seed(Product.rehydrate(1L, MERCHANT,
                new ProductListing("亚克力立牌", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW, List.of(sku())));
    }

    private Product seedInReview(long id, String title) {
        return products.seed(Product.rehydrate(id, MERCHANT,
                new ProductListing(title, null, null, null, null), ProductMedia.empty(),
                ProductStatus.IN_REVIEW, null, null, null, null, List.of(sku())));
    }

    private static ProductSku sku() {
        return ProductSku.create(null, "标准款",
                new SkuPricing(new BigDecimal("39.90"), null, null), 100, 0, null);
    }

    // ------------------------------------------------------------------
    // 用户的硬性要求：管理员的处置能力与审核开关无关
    // ------------------------------------------------------------------

    @Test
    void adminCanSuspendEditAndDeleteWhenProductReviewIsTurnedOff() {
        // 关掉审核开关后商户直接上架、从未进过审核队列。管理员依然要能处置。
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.requireProductReview()).thenReturn(false);
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, MERCHANT_OWNER);
        MerchantProductService merchantService = new MerchantProductService(
                products, merchants.workspace(), new InMemoryProductCategories(),
                settings, new ProductDescriptionService(new com.eypasoft.euframe.commerce.product.adapter.out.sanitization.JsoupProductDescriptionSanitizer(),
                mock(com.eypasoft.euframe.commerce.product.application.port.out.ProductImageAccessPort.class),
                mock(com.eypasoft.euframe.commerce.product.application.port.out.ProductDescriptionImages.class)),
                Clock.fixed(NOW, ZoneOffset.UTC));

        ProductView created = merchantService.createDraft(MERCHANT_OWNER,
                new ProductListing("亚克力立牌", null, null, null, null), ProductMedia.empty());
        merchantService.saveSku(created.id(), MERCHANT_OWNER, new MerchantProductService.SkuCommand(
                null, null, "标准款", new BigDecimal("39.90"), null, null, 100, 0, null));
        ProductView listed = merchantService.submitForListing(created.id(), MERCHANT_OWNER);
        assertThat(listed.status()).isEqualTo(ProductStatus.LISTED);

        // 这三件事都不读 requireProductReview，开关关着也必须成立
        assertThatCode(() -> service.edit(created.id(), ADMIN, "管理员改过的标题", null, null, null, null))
                .doesNotThrowAnyException();
        ProductView suspended = service.suspend(created.id(), ADMIN, "售假");
        assertThat(suspended.status()).isEqualTo(ProductStatus.SUSPENDED);
        assertThat(suspended.title()).isEqualTo("管理员改过的标题");

        service.delete(created.id());
        assertThat(products.contains(created.id())).isFalse();
    }

    @Test
    void adminEditDoesNotPushTheProductBackIntoReview() {
        Product listed = seedListed();

        ProductView edited = service.edit(listed.id(), ADMIN, "改过的标题", "副标题", "详情", null, null);

        // 管理员改动是权威操作；退回审核等于把它降格成一次商户提交
        assertThat(edited.status()).isEqualTo(ProductStatus.LISTED);
        assertThat(edited.title()).isEqualTo("改过的标题");
        assertThat(edited.subtitle()).isEqualTo("副标题");
    }

    @Test
    void suspendingRecordsWhoDidItAndWhy() {
        Product listed = seedListed();

        ProductView suspended = service.suspend(listed.id(), ADMIN, "商品描述涉嫌侵权");

        assertThat(suspended.status()).isEqualTo(ProductStatus.SUSPENDED);
        assertThat(suspended.reviewerUserId()).isEqualTo(ADMIN);
        assertThat(suspended.reviewNote()).isEqualTo("商品描述涉嫌侵权");
        assertThat(suspended.reviewedAt()).isEqualTo(NOW);
    }

    @Test
    void reviewQueueOnlyContainsProductsAwaitingReview() {
        seedListed();
        seedInReview(2L, "待审商品");

        var queue = service.list(ProductStatus.IN_REVIEW, new PageWindow(0, 20));

        assertThat(queue.content()).singleElement()
                .extracting(ProductView::title).isEqualTo("待审商品");
    }

    @Test
    void approvingPutsTheProductOnSaleAndStampsTheDecision() {
        Product pending = seedInReview(1L, "待审商品");

        ProductView approved = service.approve(pending.id(), ADMIN, "资料齐全");

        assertThat(approved.status()).isEqualTo(ProductStatus.LISTED);
        assertThat(approved.listedAt()).isEqualTo(NOW);
        assertThat(approved.reviewerUserId()).isEqualTo(ADMIN);
    }

    @Test
    void deletingSomethingThatIsNotThereIsA404NotA500() {
        // 直接 deleteById 会让 Spring Data 抛 EmptyResultDataAccessException（500），
        // 而这本该是一次普通的"找不到"。
        assertThatThrownBy(() -> service.delete(999L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("商品不存在");
    }

    @Test
    void reinstatingReturnsControlToTheMerchantRatherThanRelistingDirectly() {
        Product listed = seedListed();
        service.suspend(listed.id(), ADMIN, "违规");

        ProductView reinstated = service.reinstate(listed.id(), ADMIN, "申诉通过");

        assertThat(reinstated.status()).isEqualTo(ProductStatus.DRAFT);
    }
}
