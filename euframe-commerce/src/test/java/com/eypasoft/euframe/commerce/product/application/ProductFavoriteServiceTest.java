package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.product.adapter.in.web.dto.StorefrontProductResponse;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProductFavoriteServiceTest {

    private static final long BUYER = 21L;
    private static final long SOMEONE_ELSE = 99L;
    private static final long MERCHANT = 11L;
    private static final Instant NOW = Instant.parse("2026-09-23T08:00:00Z");
    private static final PageWindow FIRST_PAGE = new PageWindow(0, 20);

    private InMemoryProducts products;
    private InMemoryProductFavorites favorites;
    private RuntimeSettingsProvider settings;
    private final InMemoryProductDiscounts discounts = new InMemoryProductDiscounts();
    private ProductFavoriteService service;

    @BeforeEach
    void setUp() {
        products = new InMemoryProducts();
        // 「在售才计入」在真库里是 JPQL 的 EXISTS 子句；替身靠这个谓词复现同样的行为
        favorites = new InMemoryProductFavorites(productId -> products.findById(productId)
                .map(product -> product.status().isPurchasable())
                .orElse(false));
        settings = mock(RuntimeSettingsProvider.class);
        when(settings.mallEnabled()).thenReturn(true);
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, 31L);
        service = new ProductFavoriteService(favorites, products, merchants.directory(), settings,
                discounts.service(products, merchants, Clock.fixed(NOW, ZoneOffset.UTC)));
    }

    /** 落一件在售商品，返回商品 id。 */
    private long listedProduct(String title) {
        Product product = Product.draft(MERCHANT,
                new ProductListing(title, null, null, null, null), ProductMedia.empty());
        product.addSku(ProductSku.create(null, "标准款",
                new SkuPricing(new BigDecimal("39.90"), null, null), 10, 0, null));
        product.submitForListing(false, NOW);
        return products.seed(product).id();
    }

    // ------------------------------------------------------------------
    // 收藏与取消
    // ------------------------------------------------------------------

    @Test
    void favouritingTwiceIsNotAnError() {
        // 连点两下心形是常见操作，报 409 只会让人困惑
        long productId = listedProduct("亚克力立牌");

        assertThat(service.add(BUYER, productId)).isTrue();
        assertThat(service.add(BUYER, productId)).isTrue();
        assertThat(service.countMine(BUYER)).isEqualTo(1);
    }

    @Test
    void unfavouritingSomethingNeverFavouritedIsNotAnError() {
        // 与收藏对称：两边都以「最终状态」为准，而不是「这次改动是否生效」
        long productId = listedProduct("亚克力立牌");

        assertThat(service.remove(BUYER, productId)).isFalse();
        assertThat(service.countMine(BUYER)).isZero();
    }

    @Test
    void favouritesAreScopedToTheirOwner() {
        long productId = listedProduct("亚克力立牌");
        service.add(BUYER, productId);

        assertThat(service.countMine(BUYER)).isEqualTo(1);
        assertThat(service.countMine(SOMEONE_ELSE)).isZero();
        assertThat(service.listMine(SOMEONE_ELSE, FIRST_PAGE).content()).isEmpty();
    }

    @Test
    void favouritingSomethingNotOnSaleIsNotFound() {
        Product draft = Product.draft(MERCHANT,
                new ProductListing("还没上架的", null, null, null, null), ProductMedia.empty());
        long draftId = products.seed(draft).id();

        assertThatThrownBy(() -> service.add(BUYER, draftId))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("商品不存在");
    }

    // ------------------------------------------------------------------
    // 可见性：下架的商品不计入、也不出现
    // ------------------------------------------------------------------

    @Test
    void aDelistedProductDropsOutOfBothTheListAndTheCount() {
        // 「收藏 2 件」点进去只有 1 件是最容易出的对不上，所以两处用同一条口径
        long stillListed = listedProduct("还在售的");
        long willBeDelisted = listedProduct("要下架的");
        service.add(BUYER, stillListed);
        service.add(BUYER, willBeDelisted);
        assertThat(service.countMine(BUYER)).isEqualTo(2);

        Product product = products.findById(willBeDelisted).orElseThrow();
        product.delistByMerchant();
        products.seed(product);

        assertThat(service.countMine(BUYER)).isEqualTo(1);
        assertThat(service.listMine(BUYER, FIRST_PAGE).content())
                .singleElement()
                .satisfies(view -> assertThat(view.product().title()).isEqualTo("还在售的"));
    }

    @Test
    void theFavouriteSurvivesADelistAndComesBackWithTheProduct() {
        // 商户只是临时下架，回来之后买家的收藏应当还在——收藏记录本身不删
        long productId = listedProduct("临时下架的");
        service.add(BUYER, productId);

        Product product = products.findById(productId).orElseThrow();
        product.delistByMerchant();
        products.seed(product);
        assertThat(service.countMine(BUYER)).isZero();

        // 商户重新上架走的是同一条提交路径（审核开关关闭时直接在售）
        Product back = products.findById(productId).orElseThrow();
        back.submitForListing(false, NOW);
        products.seed(back);

        assertThat(service.countMine(BUYER)).isEqualTo(1);
    }

    // ------------------------------------------------------------------
    // 列表
    // ------------------------------------------------------------------

    @Test
    void theListIsNewestFavouriteFirstAndCarriesTheSellerName() {
        long first = listedProduct("先收藏的");
        long second = listedProduct("后收藏的");
        service.add(BUYER, first);
        service.add(BUYER, second);

        PageResult<StorefrontProductCardView> page = service.listMine(BUYER, FIRST_PAGE);

        assertThat(page.content()).extracting(view -> view.product().title())
                .containsExactly("后收藏的", "先收藏的");
        assertThat(page.content().getFirst().merchantName()).isEqualTo(MerchantStorageStub.DISPLAY_NAME);
        assertThat(page.totalElements()).isEqualTo(2);
    }

    @Test
    void filterFavoritedAnswersForAWholePageAtOnce() {
        // 店面一页二十件商品，逐件问就是二十次往返
        long favourited = listedProduct("收藏了的");
        long notFavourited = listedProduct("没收藏的");
        service.add(BUYER, favourited);

        assertThat(service.filterFavorited(BUYER, List.of(favourited, notFavourited)))
                .containsExactly(favourited);
        // 未登录：返回空集，调用方不必先判登录
        assertThat(service.filterFavorited(null, List.of(favourited))).isEmpty();
    }

    // ------------------------------------------------------------------
    // 商城总开关
    // ------------------------------------------------------------------

    @Test
    void everythingIsBlockedWhileTheMallIsClosed() {
        // 前端的模块开关只是不显示入口，直接请求接口仍然要被挡住
        long productId = listedProduct("亚克力立牌");
        service.add(BUYER, productId);
        when(settings.mallEnabled()).thenReturn(false);

        assertThatThrownBy(() -> service.add(BUYER, productId))
                .isInstanceOf(BusinessException.class).hasMessageContaining("暂未开放");
        assertThatThrownBy(() -> service.listMine(BUYER, FIRST_PAGE))
                .isInstanceOf(BusinessException.class).hasMessageContaining("暂未开放");
    }

    @Test
    void theStatisticsProviderReportsZeroForAnonymousCallers() {
        // 个人资料接口对未登录/不存在的用户也会被调到，不该因此炸掉
        CommerceUserStatisticsService statistics = new CommerceUserStatisticsService(service);

        assertThat(statistics.favoriteProductCount(null)).isZero();
        assertThat(statistics.favoriteProductCount(0L)).isZero();
    }

    @Test
    void theFavoritesListShowsTheSamePriceAsTheStorefront() {
        long productId = listedProduct("亚克力立牌");
        service.add(BUYER, productId);
        discounts.save(new ProductDiscount(productId, null, new BigDecimal("0.50"), NOW.minusSeconds(60), NOW.plusSeconds(60)));

        StorefrontProductCardView favorite = service.listMine(BUYER, FIRST_PAGE).content().getFirst();

        assertThat(favorite.product().activeSkus().getFirst().priceAmount()).isEqualByComparingTo("39.90");
        assertThat(favorite.productDiscount()).isNotNull();
        assertThat(StorefrontProductResponse.of(favorite).minPriceAmount()).isEqualByComparingTo("19.95");
    }

    @Test
    void listMineLoadsCardProjectionsPreservingFavoriteOrderAndSkippingMissingProducts() {
        ProductPersistencePort mockProducts = mock(ProductPersistencePort.class);
        InMemoryProductFavorites localFavorites = new InMemoryProductFavorites(productId -> true);
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, 31L);
        ProductFavoriteService localService = new ProductFavoriteService(localFavorites, mockProducts,
                merchants.directory(), settings,
                discounts.service(mockProducts, merchants, Clock.fixed(NOW, ZoneOffset.UTC)));

        localFavorites.add(BUYER, 10L);
        localFavorites.add(BUYER, 20L);
        localFavorites.add(BUYER, 30L);

        ProductPersistencePort.ProductCard card10 = new ProductPersistencePort.ProductCard(
                10L, MERCHANT, null, "商品A", null, null, NOW,
                List.of(new ProductPersistencePort.ActiveSkuPricing(new BigDecimal("19.90"), null, null, 5)));
        ProductPersistencePort.ProductCard card30 = new ProductPersistencePort.ProductCard(
                30L, MERCHANT, null, "商品C", null, null, NOW,
                List.of(new ProductPersistencePort.ActiveSkuPricing(new BigDecimal("59.90"), null, null, 3)));
        // 端口不保证顺序，且 20L 已下架未返回
        when(mockProducts.findListedCardsByIds(List.of(30L, 20L, 10L))).thenReturn(List.of(card10, card30));

        PageResult<StorefrontProductCardView> page = localService.listMine(BUYER, FIRST_PAGE);

        assertThat(page.content()).extracting(view -> view.product().id()).containsExactly(30L, 10L);
        assertThat(page.content()).extracting(view -> view.product().title()).containsExactly("商品C", "商品A");
        assertThat(page.content()).allSatisfy(view ->
                assertThat(view.merchantName()).isEqualTo(MerchantStorageStub.DISPLAY_NAME));
        assertThat(page.totalElements()).isEqualTo(3);

        verify(mockProducts).findListedCardsByIds(List.of(30L, 20L, 10L));
        verify(mockProducts, never()).findListedByIds(any());
        verify(mockProducts, never()).findById(anyLong());
    }

    @Test
    void addChecksListedStatusWithoutLoadingFullProductAggregate() {
        ProductPersistencePort mockProducts = mock(ProductPersistencePort.class);
        InMemoryProductFavorites localFavorites = new InMemoryProductFavorites(productId -> productId == 10L);
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, 31L);
        ProductFavoriteService localService = new ProductFavoriteService(localFavorites, mockProducts,
                merchants.directory(), settings,
                discounts.service(mockProducts, merchants, Clock.fixed(NOW, ZoneOffset.UTC)));

        when(mockProducts.isListed(10L)).thenReturn(true);
        when(mockProducts.isListed(20L)).thenReturn(false);

        assertThat(localService.add(BUYER, 10L)).isTrue();
        assertThatThrownBy(() -> localService.add(BUYER, 20L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException biz = (BusinessException) ex;
                    assertThat(biz.getStatus()).isEqualTo(404);
                    assertThat(biz.getMessageKey()).isEqualTo("commerce.product.not_found");
                    assertThat(biz.getMessage()).isEqualTo("商品不存在");
                });

        verify(mockProducts).isListed(10L);
        verify(mockProducts).isListed(20L);
        verify(mockProducts, never()).findById(anyLong());
    }
}
