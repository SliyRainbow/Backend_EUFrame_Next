package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductDiscountServiceTest {

    private static final long MERCHANT = 11L;
    private static final long SHOPKEEPER = 31L;
    private static final long OTHER_MERCHANT = 12L;
    private static final long OTHER_KEEPER = 32L;
    private static final long SUSPENDED = 13L;
    private static final long SUSPENDED_KEEPER = 33L;
    private static final Instant NOW = Instant.parse("2026-10-20T08:00:00Z");
    private static final BigDecimal RATE = new BigDecimal("0.80");

    private final InMemoryProducts products = new InMemoryProducts();
    private final InMemoryProductDiscounts sales = new InMemoryProductDiscounts();
    private final ProductDiscountService service = sales.service(products, new MerchantStorageStub(MERCHANT, SHOPKEEPER)
                    .withShop(OTHER_MERCHANT, OTHER_KEEPER)
                    .withShop(SUSPENDED, SUSPENDED_KEEPER, MerchantStatus.SUSPENDED),
            Clock.fixed(NOW, ZoneOffset.UTC));

    private long productOf(long merchantId) {
        Product product = Product.draft(merchantId,
                new ProductListing("亚克力立牌", null, null, null, null), ProductMedia.empty());
        product.addSku(ProductSku.create(null, "标准款",
                new SkuPricing(new BigDecimal("39.90"), null, null), 10, 0, null));
        product.submitForListing(false, NOW);
        return products.seed(product).id();
    }

    @Test
    void aShopkeeperCanMaintainAndCancelANamedOngoingPromotion() {
        long productId = productOf(MERCHANT);
        var saved = service.save(SHOPKEEPER, productId, "消费立减", new BigDecimal("0.50"), NOW.minus(Duration.ofDays(366)), null);
        assertThat(service.activeDiscountsOf(List.of(productId))).containsEntry(productId, saved);
        assertThat(service.mine(SHOPKEEPER, productId)).contains(saved);
        service.cancel(SHOPKEEPER, productId);
        assertThat(service.activeDiscountsOf(List.of(productId))).isEmpty();
        assertThat(products.findById(productId).orElseThrow().skus().getFirst().pricing().amount()).isEqualByComparingTo("39.90");
    }

    @Test
    void theShopkeeperSetsASaleThatAppliesWithinItsWindow() {
        long running = productOf(MERCHANT);
        long upcoming = productOf(MERCHANT);

        service.save(SHOPKEEPER, running, null, RATE, NOW.minusSeconds(60), NOW.plus(Duration.ofDays(2)));
        service.save(SHOPKEEPER, upcoming, null, RATE, NOW.plusSeconds(3600), NOW.plus(Duration.ofDays(1)));

        // 店主看得到还没开始的；算价只认此刻在进行的
        assertThat(service.mine(SHOPKEEPER, upcoming)).isPresent();
        assertThat(service.activeDiscountsOf(List.of(running, upcoming))).containsOnlyKeys(running);
    }

    @Test
    void aSaleThatIsAlreadyOverIsRefused() {
        long productId = productOf(MERCHANT);

        assertThatThrownBy(() -> service.save(SHOPKEEPER, productId, null, RATE, NOW.minus(Duration.ofDays(2)), NOW))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getMessageKey()).isEqualTo("commerce.product_discount.already_over"));
        assertThat(sales.findByProduct(productId)).isEmpty();
    }

    @Test
    void cancellingEndsTheSaleAtOnce() {
        long productId = productOf(MERCHANT);
        service.save(SHOPKEEPER, productId, null, RATE, NOW.minusSeconds(60), NOW.plusSeconds(3600));

        service.cancel(SHOPKEEPER, productId);

        assertThat(service.mine(SHOPKEEPER, productId)).isEmpty();
        assertThat(service.activeDiscountsOf(List.of(productId))).isEmpty();
    }

    @Test
    void someoneElsesProductLooksLikeItDoesNotExist() {
        long theirs = productOf(OTHER_MERCHANT);
        service.save(OTHER_KEEPER, theirs, null, RATE, NOW, NOW.plusSeconds(60));

        // 不是你的与不存在一样是 404：403 等于确认这个 id 存在
        assertNotFound(() -> service.mine(SHOPKEEPER, theirs));
        assertNotFound(() -> service.save(SHOPKEEPER, theirs, null, new BigDecimal("0.10"), NOW, NOW.plusSeconds(60)));
        assertNotFound(() -> service.cancel(SHOPKEEPER, theirs));
        assertNotFound(() -> service.mine(SHOPKEEPER, 404L));
        assertThat(sales.findByProduct(theirs)).hasValueSatisfying(sale ->
                assertThat(sale.rate()).isEqualByComparingTo(RATE));
    }

    @Test
    void aSuspendedShopCanLookButNotChange() {
        long productId = productOf(SUSPENDED);

        assertThat(service.mine(SUSPENDED_KEEPER, productId)).isEmpty();
        assertThatThrownBy(() -> service.save(SUSPENDED_KEEPER, productId, null, RATE, NOW, NOW.plusSeconds(60)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不可经营");
        assertThatThrownBy(() -> service.cancel(SUSPENDED_KEEPER, productId))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不可经营");
    }

    @Test
    void theEffectivePriceIsTheRegularOneWithoutARunningSale() {
        ProductSku sku = ProductSku.create(null, "标准款", new SkuPricing(new BigDecimal("39.90"), 400L, null),
                10, 0, null);
        ProductDiscount sale = new ProductDiscount(1L, null, RATE, NOW, NOW.plusSeconds(60));

        assertThat(ProductDiscountService.effectivePricing(sku, null)).isEqualTo(sku.pricing());
        assertThat(ProductDiscountService.effectivePricing(sku, sale).amount()).isEqualByComparingTo("31.92");
    }

    private static void assertNotFound(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getStatus()).isEqualTo(404));
    }
}
