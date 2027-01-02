package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.application.port.in.ProductSkuView;
import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductCategoryPersistencePort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductCategory;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.common.concurrent.BoundedReadExecutors;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StorefrontServiceTest {

    private static final long MERCHANT = 11L;
    private static final long OWNER = 21L;
    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");

    private InMemoryProducts products;
    private InMemoryProductCategories categories;
    private RuntimeSettingsProvider settings;
    private InMemoryProductDiscounts discounts;
    private StorefrontService storefront;
    private MerchantStorageStub merchants;

    @BeforeEach
    void setUp() {
        products = new InMemoryProducts();
        categories = new InMemoryProductCategories();
        categories.seed(ProductCategory.rehydrate(1L, null, "physical", "实物商品", null, 0, true));
        settings = mock(RuntimeSettingsProvider.class);
        when(settings.mallEnabled()).thenReturn(true);
        discounts = new InMemoryProductDiscounts();
        merchants = new MerchantStorageStub(MERCHANT, OWNER);
        storefront = new StorefrontService(products, categories, merchants.directory(), settings,
                discounts.service(products, merchants, Clock.fixed(NOW, ZoneOffset.UTC)));
    }

    private static ProductSku sku() {
        return ProductSku.create(null, "标准款",
                new SkuPricing(new BigDecimal("39.90"), null, null), 100, 0, null);
    }

    @Test
    void shopCatalogFiltersBeforePaginationAndHiddenShopsCannotBeOpened() {
        seed(1L, "本店在售", ProductStatus.LISTED);
        products.seed(Product.rehydrate(2L, 12L, new ProductListing("别店在售", null, null, null, null),
                ProductMedia.empty(), ProductStatus.LISTED, null, null, null, NOW, List.of(sku())));
        var page = storefront.list(MERCHANT, null, null, StorefrontSort.LATEST, new PageWindow(0, 1));
        assertThat(page.totalElements()).isEqualTo(1);
        assertThat(page.content()).singleElement().extracting(view -> view.product().title()).isEqualTo("本店在售");
        merchants.withShop(MERCHANT, OWNER, com.eypasoft.euframe.commerce.domain.MerchantStatus.SUSPENDED);
        assertThatThrownBy(() -> storefront.list(MERCHANT, null, null, StorefrontSort.LATEST, new PageWindow(0, 20)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> storefront.get(1L)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getStatus()).isEqualTo(404));
    }

    private Product seed(long id, String title, ProductStatus status) {
        return seed(id, title, null, null, status);
    }

    private Product seed(long id, String title, String subtitle, Long categoryId, ProductStatus status) {
        return products.seed(Product.rehydrate(id, MERCHANT,
                new ProductListing(title, subtitle, null, null, categoryId), ProductMedia.empty(),
                status, null, null, null, status.isPurchasable() ? NOW : null, List.of(sku())));
    }

    @Test
    void onlyListedProductsAreVisibleToBuyers() {
        seed(1L, "在售的", ProductStatus.LISTED);
        seed(2L, "草稿", ProductStatus.DRAFT);
        seed(3L, "待审的", ProductStatus.IN_REVIEW);
        seed(4L, "被下架的", ProductStatus.SUSPENDED);

        var page = storefront.list(null, null, StorefrontSort.LATEST, new PageWindow(0, 20));

        assertThat(page.content()).singleElement()
                .extracting(view -> view.product().title()).isEqualTo("在售的");
    }

    @Test
    void aProductThatIsNotOnSaleIsNotJustHiddenButAbsent() {
        seed(2L, "草稿", ProductStatus.DRAFT);

        // 「看得到但点不了」会把商户的草稿标题泄露给买家；这里必须是查不到
        assertThatThrownBy(() -> storefront.get(2L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("商品不存在");
    }

    @Test
    void listedProductsResolveToTheirSellerName() {
        seed(1L, "在售的", ProductStatus.LISTED);

        var view = storefront.get(1L);

        assertThat(view.merchantName()).isEqualTo(MerchantStorageStub.DISPLAY_NAME);
    }

    @Test
    void anUnknownSellerLeavesTheNameNullRatherThanFailingTheWholePage() {
        // 商户被删或被停用时，店面不该整页 500，卖家名留空由展示层兜底
        products.seed(Product.rehydrate(1L, 999L,
                new ProductListing("孤儿商品", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW, List.of(sku())));

        var page = storefront.list(null, null, StorefrontSort.LATEST, new PageWindow(0, 20));

        assertThat(page.content()).singleElement()
                .extracting(StorefrontProductCardView::merchantName).isNull();
    }

    @Test
    void turningTheMallOffBlocksTheApiNotJustTheLink() {
        when(settings.mallEnabled()).thenReturn(false);
        seed(1L, "在售的", ProductStatus.LISTED);

        // 「关掉商城」不能只是前端把入口藏起来，直接请求接口也必须被挡
        assertThatThrownBy(() -> storefront.list(null, null, StorefrontSort.LATEST, new PageWindow(0, 20)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("暂未开放");
        assertThatThrownBy(() -> storefront.get(1L))
                .isInstanceOf(BusinessException.class).hasMessageContaining("暂未开放");
        assertThatThrownBy(() -> storefront.categories())
                .isInstanceOf(BusinessException.class).hasMessageContaining("暂未开放");
    }

    @Test
    void categoriesAreExposedForFiltering() {
        assertThat(storefront.categories()).singleElement()
                .extracting(ProductCategory::slug).isEqualTo("physical");
    }

    // ------------------------------------------------------------------
    // 分类子树过滤
    // ------------------------------------------------------------------

    @Test
    void filteringByARootCategoryIncludesItsActiveChildren() {
        // 选中「实物商品」必须能看到「亚克力」下的商品，否则根分类这个货架就只剩直挂的商品
        categories.seed(ProductCategory.rehydrate(2L, 1L, "acrylic", "亚克力", null, 0, true));
        seed(1L, "直挂根分类的", null, 1L, ProductStatus.LISTED);
        seed(2L, "挂在子分类的", null, 2L, ProductStatus.LISTED);
        seed(3L, "别的分类的", null, 99L, ProductStatus.LISTED);

        var page = storefront.list(1L, null, StorefrontSort.LATEST, new PageWindow(0, 20));

        assertThat(page.content()).extracting(view -> view.product().title())
                .containsExactlyInAnyOrder("直挂根分类的", "挂在子分类的");
    }

    @Test
    void filteringByAChildCategoryMatchesItExactly() {
        categories.seed(ProductCategory.rehydrate(2L, 1L, "acrylic", "亚克力", null, 0, true));
        seed(1L, "直挂根分类的", null, 1L, ProductStatus.LISTED);
        seed(2L, "挂在子分类的", null, 2L, ProductStatus.LISTED);

        var page = storefront.list(2L, null, StorefrontSort.LATEST, new PageWindow(0, 20));

        assertThat(page.content()).singleElement()
                .extracting(view -> view.product().title()).isEqualTo("挂在子分类的");
    }

    @Test
    void aDeactivatedChildIsNotSweptIntoItsRoot() {
        // 停用的子分类不该出现在店面筛选里，它的商品也不该被根分类带出来
        categories.seed(ProductCategory.rehydrate(2L, 1L, "acrylic", "亚克力", null, 0, false));
        seed(1L, "直挂根分类的", null, 1L, ProductStatus.LISTED);
        seed(2L, "挂在停用子分类的", null, 2L, ProductStatus.LISTED);

        var page = storefront.list(1L, null, StorefrontSort.LATEST, new PageWindow(0, 20));

        assertThat(page.content()).singleElement()
                .extracting(view -> view.product().title()).isEqualTo("直挂根分类的");
    }

    // ------------------------------------------------------------------
    // 关键词与排序透传到端口
    // ------------------------------------------------------------------

    @Test
    void theKeywordMatchesTitleAndSubtitle() {
        seed(1L, "亚克力立牌", null, null, ProductStatus.LISTED);
        seed(2L, "徽章", "亚克力材质", null, ProductStatus.LISTED);
        seed(3L, "帆布包", null, null, ProductStatus.LISTED);

        var page = storefront.list(null, "亚克力", StorefrontSort.LATEST, new PageWindow(0, 20));

        assertThat(page.content()).extracting(view -> view.product().title())
                .containsExactlyInAnyOrder("亚克力立牌", "徽章");
    }

    @Test
    void priceAscendingPutsPointsOnlyProductsLast() {
        seed(1L, "贵的", null, null, ProductStatus.LISTED);
        products.seed(Product.rehydrate(2L, MERCHANT,
                new ProductListing("便宜的", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW, List.of(ProductSku.create(null, "标准款",
                        new SkuPricing(new BigDecimal("9.90"), null, null), 100, 0, null))));
        products.seed(Product.rehydrate(3L, MERCHANT,
                new ProductListing("纯积分的", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW, List.of(ProductSku.create(null, "永久",
                        new SkuPricing(null, 500L, null), 100, 0, null))));

        var page = storefront.list(null, null, StorefrontSort.PRICE_ASC, new PageWindow(0, 20));

        // 现金与积分没有汇率，纯积分商品沉底而不是混在中间
        assertThat(page.content()).extracting(view -> view.product().title())
                .containsExactly("便宜的", "贵的", "纯积分的");
    }

    @Test
    void suggestReturnsListedTitlesOnly() {
        seed(1L, "亚克力立牌", ProductStatus.LISTED);
        seed(2L, "亚克力钥匙扣", ProductStatus.LISTED);
        seed(3L, "亚克力（还没上架）", ProductStatus.DRAFT);

        assertThat(storefront.suggest("亚克力"))
                .containsExactlyInAnyOrder("亚克力立牌", "亚克力钥匙扣");
    }

    @Test
    void suggestMatchesTitleButNotSubtitle() {
        seed(1L, "徽章", "亚克力材质", null, ProductStatus.LISTED);

        // 副标题命中而标题看不出为什么命中，联想词就成了莫名其妙冒出来的一行
        assertThat(storefront.suggest("亚克力")).isEmpty();
    }

    @Test
    void suggestIsCappedSoOneKeystrokeCannotDumpTheWholeShelf() {
        for (long id = 1; id <= StorefrontService.SUGGESTION_LIMIT + 5; id++) {
            seed(id, "挂件 " + id, ProductStatus.LISTED);
        }

        assertThat(storefront.suggest("挂件")).hasSize(StorefrontService.SUGGESTION_LIMIT);
    }

    @Test
    void suggestIsBlockedWhenTheMallIsTurnedOff() {
        when(settings.mallEnabled()).thenReturn(false);

        // 关掉商城就是整个店面下线，联想接口也不该继续吐商品名
        assertThatThrownBy(() -> storefront.suggest("挂件"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void promotionsUseTheCurrentPricesAndRespectTheMallSwitch() {
        Product product = seed(1L, "活动商品", ProductStatus.LISTED);
        discounts.save(new ProductDiscount(product.id(), "消费立减", new BigDecimal("0.50"), NOW.minusSeconds(60), null));
        assertThat(storefront.discovery().promotions()).singleElement().satisfies(view -> {
            assertThat(view.product().id()).isEqualTo(product.id());
            assertThat(view.product().activeSkus().getFirst().priceAmount()).isEqualByComparingTo("39.90");
            assertThat(view.productDiscount().name()).isEqualTo("消费立减");
            assertThat(view.productDiscount().rate()).isEqualByComparingTo("0.50");
        });
        when(settings.mallEnabled()).thenReturn(false);
        assertThatThrownBy(storefront::discovery).isInstanceOf(BusinessException.class);
    }

    @Test
    void discoveryCombinesBoundedSectionsAndLoadsAllCardsInOneBatch() {
        Product product = seed(1L, "上新", null, 1L, ProductStatus.LISTED);
        Product promotedOnly = seed(2L, "活动专享", null, 1L, ProductStatus.LISTED);
        discounts.save(new ProductDiscount(promotedOnly.id(), "消费立减", new BigDecimal("0.50"), NOW.minusSeconds(60), null));
        int callsBefore = products.listedCardsByIdsCalls();
        var discovery = storefront.discovery();
        assertThat(products.listedCardsByIdsCalls() - callsBefore).isEqualTo(1);
        assertThat(discovery.arrivals()).extracting(view -> view.product().id())
                .containsExactly(promotedOnly.id(), product.id());
        assertThat(discovery.promotions()).singleElement().satisfies(view -> {
            assertThat(view.product().id()).isEqualTo(promotedOnly.id());
            assertThat(view.productDiscount().rate()).isEqualByComparingTo("0.50");
        });
        assertThat(discovery.departments()).singleElement().satisfies(department -> {
            assertThat(department.category().id()).isEqualTo(1L);
            assertThat(department.products()).extracting(view -> view.product().id())
                    .containsExactly(promotedOnly.id(), product.id());
        });
        when(settings.mallEnabled()).thenReturn(false);
        assertThatThrownBy(storefront::discovery).isInstanceOf(BusinessException.class);
    }

    @Test
    void aRunningProductDiscountShowsTheSalePriceWithTheRegularPriceStruckThrough() {
        Product product = seed(1L, "亚克力立牌", ProductStatus.LISTED);
        discounts.save(new ProductDiscount(product.id(), null, new BigDecimal("0.80"), NOW.minusSeconds(3600),
                NOW.plusSeconds(86400)));

        StorefrontProductView detail = storefront.get(product.id());
        ProductSkuView sku = detail.product().skus().getFirst();
        assertThat(sku.priceAmount()).isEqualByComparingTo("31.92");
        assertThat(sku.originalAmount()).isEqualByComparingTo("39.90");
        assertThat(sku.regularPriceAmount()).isEqualByComparingTo("39.90");
        assertThat(detail.productDiscount().endsAt()).isEqualTo(NOW.plusSeconds(86400));
        StorefrontProductCardView card = storefront.list(null, null, StorefrontSort.LATEST, new PageWindow(0, 20))
                .content().getFirst();
        assertThat(card.productDiscount().rate()).isEqualByComparingTo("0.80");
        assertThat(card.product().activeSkus().getFirst().priceAmount()).isEqualByComparingTo("39.90");
        // 店主改商品看到的仍是原价：拿折后价当原价存回去，折扣一结束商品就永久降价了
        assertThat(ProductViews.of(product).skus().getFirst().priceAmount()).isEqualByComparingTo("39.90");
    }

    @Test
    void listCardsExcludeInactiveSkusAndPreserveActivePricing() {
        ProductSku active = ProductSku.rehydrate(10L, null, "在售款",
                new SkuPricing(new BigDecimal("29.90"), null, new BigDecimal("39.90")), null, 0, true, null);
        ProductSku inactive = ProductSku.rehydrate(11L, null, "停用款",
                new SkuPricing(new BigDecimal("1.00"), null, null), 10, 1, false, null);
        products.seed(Product.rehydrate(1L, MERCHANT,
                new ProductListing("挂件", "副标题", "很长的正文", "/cover.png", 1L),
                new ProductMedia("/video.mp4", List.of("/img1.png"), List.of(new ProductMedia.ProductAttribute("材质", "亚克力"))),
                ProductStatus.LISTED, null, null, null, NOW, List.of(active, inactive)));

        var card = storefront.list(null, null, StorefrontSort.LATEST, new PageWindow(0, 20)).content().getFirst();

        assertThat(card.product().title()).isEqualTo("挂件");
        assertThat(card.product().activeSkus()).singleElement().satisfies(pricing -> {
            assertThat(pricing.priceAmount()).isEqualByComparingTo("29.90");
            assertThat(pricing.originalAmount()).isEqualByComparingTo("39.90");
            assertThat(pricing.stockQuantity()).isNull();
        });
    }

    // ------------------------------------------------------------------
    // 货币、价格区间、有货筛选与积分排序
    // ------------------------------------------------------------------

    @Test
    void currencyPriceRangeAndInStockFiltersApplyToTheSameActiveSku() {
        products.seed(Product.rehydrate(1L, MERCHANT,
                new ProductListing("现金有货", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW, List.of(
                        ProductSku.rehydrate(101L, null, "标准款",
                                new SkuPricing(new BigDecimal("50.00"), null, null), 5, 0, true, null))));
        products.seed(Product.rehydrate(2L, MERCHANT,
                new ProductListing("现金售罄且高价有货", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW, List.of(
                        ProductSku.rehydrate(201L, null, "低价售罄",
                                new SkuPricing(new BigDecimal("50.00"), null, null), 0, 0, true, null),
                        ProductSku.rehydrate(202L, null, "高价有货",
                                new SkuPricing(new BigDecimal("200.00"), null, null), 10, 1, true, null))));
        products.seed(Product.rehydrate(3L, MERCHANT,
                new ProductListing("积分无限库存", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW, List.of(
                        ProductSku.rehydrate(301L, null, "兑换款",
                                new SkuPricing(null, 300L, null), null, 0, true, null))));
        products.seed(Product.rehydrate(4L, MERCHANT,
                new ProductListing("积分售罄", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW, List.of(
                        ProductSku.rehydrate(401L, null, "兑换款",
                                new SkuPricing(null, 200L, null), 0, 0, true, null))));

        var cashInRangeInStock = storefront.list(null, null, null, StorefrontSort.LATEST,
                new StorefrontFilter(StorefrontCurrency.CASH, new BigDecimal("20"), new BigDecimal("100"), true),
                new PageWindow(0, 20));
        assertThat(cashInRangeInStock.content()).extracting(v -> v.product().title())
                .containsExactly("现金有货");

        var pointsInRangeInStock = storefront.list(null, null, null, StorefrontSort.LATEST,
                new StorefrontFilter(StorefrontCurrency.POINTS, null, new BigDecimal("500"), true),
                new PageWindow(0, 20));
        assertThat(pointsInRangeInStock.content()).extracting(v -> v.product().title())
                .containsExactly("积分无限库存");
    }

    @Test
    void pointsCurrencySortsPriceAscendingAndDescendingByPointsPrice() {
        products.seed(Product.rehydrate(1L, MERCHANT,
                new ProductListing("纯现金", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW, List.of(
                        ProductSku.rehydrate(101L, null, "现金款",
                                new SkuPricing(new BigDecimal("10.00"), null, null), 10, 0, true, null))));
        products.seed(Product.rehydrate(2L, MERCHANT,
                new ProductListing("积分高", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW, List.of(
                        ProductSku.rehydrate(201L, null, "积分款",
                                new SkuPricing(null, 800L, null), 10, 0, true, null))));
        products.seed(Product.rehydrate(3L, MERCHANT,
                new ProductListing("积分低", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW, List.of(
                        ProductSku.rehydrate(301L, null, "积分款",
                                new SkuPricing(null, 200L, null), 10, 0, true, null))));

        StorefrontFilter pointsOnly = new StorefrontFilter(StorefrontCurrency.POINTS, null, null, false);
        assertThat(storefront.list(null, null, null, StorefrontSort.PRICE_ASC, pointsOnly, new PageWindow(0, 20))
                .content()).extracting(v -> v.product().title()).containsExactly("积分低", "积分高");
        assertThat(storefront.list(null, null, null, StorefrontSort.PRICE_DESC, pointsOnly, new PageWindow(0, 20))
                .content()).extracting(v -> v.product().title()).containsExactly("积分高", "积分低");
    }

    @Test
    void salesAndRatingSortsOrderWithTieBreakers() {
        products.seed(Product.rehydrate(1L, MERCHANT,
                new ProductListing("热销款", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW.minusSeconds(300), List.of(sku())));
        products.seed(Product.rehydrate(2L, MERCHANT,
                new ProductListing("同销量高收藏", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW.minusSeconds(200), List.of(sku())));
        products.seed(Product.rehydrate(3L, MERCHANT,
                new ProductListing("同销量低收藏", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW.minusSeconds(100), List.of(sku())));
        products.seed(Product.rehydrate(4L, MERCHANT,
                new ProductListing("无销量新品", null, null, null, null), ProductMedia.empty(),
                ProductStatus.LISTED, null, null, null, NOW, List.of(sku())));

        products.setSalesMetrics(1L, 12L, 1L);
        products.setSalesMetrics(2L, 5L, 8L);
        products.setSalesMetrics(3L, 5L, 2L);
        products.setSalesMetrics(4L, 0L, 0L);

        assertThat(storefront.list(null, null, null, StorefrontSort.SALES_DESC, StorefrontFilter.NONE, new PageWindow(0, 20))
                .content()).extracting(v -> v.product().title())
                .containsExactly("热销款", "同销量高收藏", "同销量低收藏", "无销量新品");

        products.setRatingMetrics(1L, 4.5, 10L);
        products.setRatingMetrics(2L, 5.0, 1L);
        products.setRatingMetrics(3L, 5.0, 4L);
        products.setRatingMetrics(4L, null, 0L);

        assertThat(storefront.list(null, null, null, StorefrontSort.RATING_DESC, StorefrontFilter.NONE, new PageWindow(0, 20))
                .content()).extracting(v -> v.product().title())
                .containsExactly("同销量低收藏", "同销量高收藏", "热销款", "无销量新品");
    }

    @Test
    void invalidCurrencyAndPriceBoundsThrow400BusinessException() {
        assertThat(StorefrontCurrency.parse(null)).isNull();
        assertThat(StorefrontCurrency.parse("  ")).isNull();
        assertThat(StorefrontCurrency.parse("cash")).isEqualTo(StorefrontCurrency.CASH);
        assertThat(StorefrontCurrency.parse("Points")).isEqualTo(StorefrontCurrency.POINTS);

        assertThatThrownBy(() -> StorefrontCurrency.parse("GOLD"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getMessageKey()).isEqualTo("commerce.storefront.invalid_currency_type");
                });
        assertThatThrownBy(() -> new StorefrontFilter(StorefrontCurrency.CASH, new BigDecimal("-1"), null, false))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getMessageKey()).isEqualTo("commerce.storefront.invalid_price_range");
                });
        assertThatThrownBy(() -> new StorefrontFilter(StorefrontCurrency.CASH, null, new BigDecimal("-0.01"), false))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getMessageKey()).isEqualTo("commerce.storefront.invalid_price_range");
                });
        assertThatThrownBy(() -> new StorefrontFilter(StorefrontCurrency.POINTS, new BigDecimal("500"), new BigDecimal("100"), false))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getMessageKey()).isEqualTo("commerce.storefront.invalid_price_range");
                });
    }

    // ------------------------------------------------------------------
    // 并发只读扇出、空结果短路与异常解包
    // ------------------------------------------------------------------

    @Test
    void discoveryRunsWave1FourWaysAndWave3TwoWaysConcurrentlyAndMatchesSequentialOutput() {
        Product product = seed(1L, "上新", null, 1L, ProductStatus.LISTED);
        Product promotedOnly = seed(2L, "活动专享", null, 1L, ProductStatus.LISTED);
        discounts.save(new ProductDiscount(promotedOnly.id(), "消费立减", new BigDecimal("0.50"), NOW.minusSeconds(60), null));

        StorefrontDiscoveryView sequential = storefront.discovery();

        CountDownLatch wave1Barrier = new CountDownLatch(4);
        CountDownLatch wave3Barrier = new CountDownLatch(2);
        Set<String> wave1Threads = ConcurrentHashMap.newKeySet();
        Set<String> wave3Threads = ConcurrentHashMap.newKeySet();

        ProductDiscountService realDiscounts = discounts.service(products, merchants, Clock.fixed(NOW, ZoneOffset.UTC));
        MerchantDirectory realMerchants = merchants.directory();

        ProductPersistencePort concurrentProducts = mock(ProductPersistencePort.class);
        when(concurrentProducts.findAvailableLatestIds(anyInt())).thenAnswer(inv -> {
            awaitBarrier(wave1Barrier, wave1Threads);
            return products.findAvailableLatestIds(inv.getArgument(0));
        });
        when(concurrentProducts.findCategoryPreviews(anyInt(), anyInt())).thenAnswer(inv -> {
            awaitBarrier(wave1Barrier, wave1Threads);
            return products.findCategoryPreviews(inv.getArgument(0), inv.getArgument(1));
        });
        when(concurrentProducts.findListedCardsByIds(anyCollection()))
                .thenAnswer(inv -> products.findListedCardsByIds(inv.getArgument(0)));

        ProductCategoryPersistencePort concurrentCategories = mock(ProductCategoryPersistencePort.class);
        when(concurrentCategories.findActive()).thenAnswer(inv -> {
            awaitBarrier(wave1Barrier, wave1Threads);
            return categories.findActive();
        });

        ProductDiscountService concurrentDiscounts = mock(ProductDiscountService.class);
        when(concurrentDiscounts.promotedSales(anyInt())).thenAnswer(inv -> {
            awaitBarrier(wave1Barrier, wave1Threads);
            return realDiscounts.promotedSales(inv.getArgument(0));
        });
        when(concurrentDiscounts.activeDiscountsOf(anyCollection())).thenAnswer(inv -> {
            awaitBarrier(wave3Barrier, wave3Threads);
            return realDiscounts.activeDiscountsOf(inv.getArgument(0));
        });

        MerchantDirectory concurrentMerchants = mock(MerchantDirectory.class);
        when(concurrentMerchants.summariesOf(anyCollection())).thenAnswer(inv -> {
            awaitBarrier(wave3Barrier, wave3Threads);
            return realMerchants.summariesOf(inv.getArgument(0));
        });

        ExecutorService executor = new StorefrontReadExecutorConfig().storefrontReadExecutor(6, 16);
        try {
            StorefrontService parallel = new StorefrontService(
                    concurrentProducts, concurrentCategories, concurrentMerchants, settings, concurrentDiscounts, executor);
            StorefrontDiscoveryView parallelResult = parallel.discovery();

            assertThat(parallelResult).isEqualTo(sequential);
            assertThat(wave1Threads).hasSize(4).allSatisfy(name -> assertThat(name).startsWith("storefront-read-"));
            assertThat(wave3Threads).hasSize(2).allSatisfy(name -> assertThat(name).startsWith("storefront-read-"));
            assertThat(parallelResult.arrivals()).extracting(v -> v.product().id())
                    .containsExactly(promotedOnly.id(), product.id());
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void discoveryShortCircuitsWave2AndWave3WhenWave1HasNoProductIds() {
        ProductPersistencePort mockProducts = mock(ProductPersistencePort.class);
        when(mockProducts.findAvailableLatestIds(anyInt())).thenReturn(List.of());
        when(mockProducts.findCategoryPreviews(anyInt(), anyInt())).thenReturn(List.of());

        ProductCategoryPersistencePort mockCategories = mock(ProductCategoryPersistencePort.class);
        when(mockCategories.findActive()).thenReturn(categories.findActive());

        MerchantDirectory mockMerchants = mock(MerchantDirectory.class);
        ProductDiscountService mockDiscounts = mock(ProductDiscountService.class);
        when(mockDiscounts.promotedSales(anyInt())).thenReturn(List.of());

        ExecutorService executor = new StorefrontReadExecutorConfig().storefrontReadExecutor(6, 16);
        try {
            StorefrontService service = new StorefrontService(
                    mockProducts, mockCategories, mockMerchants, settings, mockDiscounts, executor);
            StorefrontDiscoveryView result = service.discovery();

            assertThat(result).isEqualTo(new StorefrontDiscoveryView(List.of(), List.of(), List.of()));
            verify(mockProducts, never()).findListedCardsByIds(anyCollection());
            verify(mockMerchants, never()).summariesOf(anyCollection());
            verify(mockDiscounts, never()).activeDiscountsOf(anyCollection());
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void listRunsMerchantAndDiscountEnrichmentConcurrentlyAndShortCircuitsEmptyPage() {
        Product product = seed(1L, "在售商品", null, 1L, ProductStatus.LISTED);
        discounts.save(new ProductDiscount(product.id(), "限时折扣", new BigDecimal("0.80"), NOW.minusSeconds(60), null));

        var sequential = storefront.list(null, null, StorefrontSort.LATEST, new PageWindow(0, 20));

        CountDownLatch barrier = new CountDownLatch(2);
        Set<String> threads = ConcurrentHashMap.newKeySet();
        MerchantDirectory realMerchants = merchants.directory();
        ProductDiscountService realDiscounts = discounts.service(products, merchants, Clock.fixed(NOW, ZoneOffset.UTC));

        MerchantDirectory concurrentMerchants = mock(MerchantDirectory.class);
        when(concurrentMerchants.summariesOf(anyCollection())).thenAnswer(inv -> {
            awaitBarrier(barrier, threads);
            return realMerchants.summariesOf(inv.getArgument(0));
        });

        ProductDiscountService concurrentDiscounts = mock(ProductDiscountService.class);
        when(concurrentDiscounts.activeDiscountsOf(anyCollection())).thenAnswer(inv -> {
            awaitBarrier(barrier, threads);
            return realDiscounts.activeDiscountsOf(inv.getArgument(0));
        });

        ExecutorService executor = new StorefrontReadExecutorConfig().storefrontReadExecutor(6, 16);
        try {
            StorefrontService parallel = new StorefrontService(
                    products, categories, concurrentMerchants, settings, concurrentDiscounts, executor);
            var parallelPage = parallel.list(null, null, StorefrontSort.LATEST, new PageWindow(0, 20));

            assertThat(parallelPage).isEqualTo(sequential);
            assertThat(threads).hasSize(2).allSatisfy(name -> assertThat(name).startsWith("storefront-read-"));

            MerchantDirectory emptyPageMerchants = mock(MerchantDirectory.class);
            ProductDiscountService emptyPageDiscounts = mock(ProductDiscountService.class);
            StorefrontService emptyCheckService = new StorefrontService(
                    products, categories, emptyPageMerchants, settings, emptyPageDiscounts, executor);
            var emptyPage = emptyCheckService.list(null, "不存在的关键词", StorefrontSort.LATEST, new PageWindow(0, 20));

            assertThat(emptyPage.content()).isEmpty();
            verify(emptyPageMerchants, never()).summariesOf(anyCollection());
            verify(emptyPageDiscounts, never()).activeDiscountsOf(anyCollection());
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void getRunsMerchantCheckAndDiscountReadConcurrentlyAndPropagatesBusinessException() {
        Product product = seed(1L, "详情商品", null, 1L, ProductStatus.LISTED);
        discounts.save(new ProductDiscount(product.id(), "立减", new BigDecimal("0.75"), NOW.minusSeconds(60), null));

        StorefrontProductView sequential = storefront.get(product.id());

        CountDownLatch barrier = new CountDownLatch(2);
        Set<String> threads = ConcurrentHashMap.newKeySet();
        MerchantDirectory realMerchants = merchants.directory();
        ProductDiscountService realDiscounts = discounts.service(products, merchants, Clock.fixed(NOW, ZoneOffset.UTC));

        MerchantDirectory concurrentMerchants = mock(MerchantDirectory.class);
        when(concurrentMerchants.requireActive(anyLong())).thenAnswer(inv -> {
            awaitBarrier(barrier, threads);
            return realMerchants.requireActive(inv.getArgument(0));
        });
        when(concurrentMerchants.summaryOf(any())).thenAnswer(inv -> realMerchants.summaryOf(inv.getArgument(0)));

        ProductDiscountService concurrentDiscounts = mock(ProductDiscountService.class);
        when(concurrentDiscounts.activeDiscountsOf(anyCollection())).thenAnswer(inv -> {
            awaitBarrier(barrier, threads);
            return realDiscounts.activeDiscountsOf(inv.getArgument(0));
        });

        ExecutorService executor = new StorefrontReadExecutorConfig().storefrontReadExecutor(6, 16);
        try {
            StorefrontService parallel = new StorefrontService(
                    products, categories, concurrentMerchants, settings, concurrentDiscounts, executor);
            StorefrontProductView parallelView = parallel.get(product.id());

            assertThat(parallelView).isEqualTo(sequential);
            assertThat(threads).hasSize(2).allSatisfy(name -> assertThat(name).startsWith("storefront-read-"));

            merchants.withShop(MERCHANT, OWNER, MerchantStatus.SUSPENDED);
            StorefrontService failingService = new StorefrontService(
                    products, categories, merchants.directory(), settings, realDiscounts, executor);
            assertThatThrownBy(() -> failingService.get(product.id()))
                    .isInstanceOfSatisfying(BusinessException.class, e -> {
                        assertThat(e.getStatus()).isEqualTo(404);
                        assertThat(e.getMessageKey()).isEqualTo("commerce.merchant.not_found");
                    });
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void springConfigBindsStorefrontReadExecutorPropertiesAndShutsDownOnClose() {
        BoundedReadExecutors.BoundedReadExecutor[] captured = new BoundedReadExecutors.BoundedReadExecutor[1];
        new ApplicationContextRunner()
                .withUserConfiguration(StorefrontReadExecutorConfig.class)
                .withPropertyValues(
                        "app.storefront.read-pool.size=4",
                        "app.storefront.read-pool.queue-capacity=8")
                .run(context -> {
                    assertThat(context).hasBean(StorefrontReadExecutorConfig.BEAN_NAME);
                    ExecutorService bean = context.getBean(StorefrontReadExecutorConfig.BEAN_NAME, ExecutorService.class);
                    assertThat(bean).isInstanceOf(BoundedReadExecutors.BoundedReadExecutor.class);
                    BoundedReadExecutors.BoundedReadExecutor pool = (BoundedReadExecutors.BoundedReadExecutor) bean;
                    captured[0] = pool;
                    assertThat(pool.getCorePoolSize()).isEqualTo(4);
                    assertThat(pool.getMaximumPoolSize()).isEqualTo(4);
                    assertThat(pool.getQueueCapacity()).isEqualTo(8);
                    assertThat(pool.getThreadNamePrefix()).isEqualTo("storefront-read-");
                    assertThat(pool.getRejectedExecutionHandler())
                            .isInstanceOf(ThreadPoolExecutor.CallerRunsPolicy.class);
                });
        assertThat(captured[0]).isNotNull();
        assertThat(captured[0].isShutdown()).isTrue();
    }

    @Test
    void parallelStorefrontMethodsHaveNoOuterTransactionalAnnotation() throws NoSuchMethodException {
        assertThat(StorefrontService.class.isAnnotationPresent(Transactional.class)).isFalse();
        Method discovery = StorefrontService.class.getMethod("discovery");
        Method get = StorefrontService.class.getMethod("get", long.class);
        Method list4 = StorefrontService.class.getMethod("list", Long.class, String.class, StorefrontSort.class, PageWindow.class);
        Method list5 = StorefrontService.class.getMethod("list", Long.class, Long.class, String.class, StorefrontSort.class, PageWindow.class);
        Method list6 = StorefrontService.class.getMethod("list", Long.class, Long.class, String.class,
                StorefrontSort.class, StorefrontFilter.class, PageWindow.class);
        assertThat(discovery.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(get.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(list4.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(list5.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(list6.isAnnotationPresent(Transactional.class)).isFalse();
    }

    private static void awaitBarrier(CountDownLatch barrier, Set<String> threads) {
        threads.add(Thread.currentThread().getName());
        barrier.countDown();
        try {
            if (!barrier.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Expected concurrent execution, but barrier timed out with remaining="
                        + barrier.getCount());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while awaiting barrier", ex);
        }
    }
}
