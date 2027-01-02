package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.order.domain.CartItem;
import com.eypasoft.euframe.commerce.product.application.InMemoryProductDiscounts;
import com.eypasoft.euframe.commerce.product.application.InMemoryProducts;
import com.eypasoft.euframe.commerce.product.application.ProductDiscountService;
import com.eypasoft.euframe.commerce.product.application.StorefrontReadExecutorConfig;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CartServiceTest {

    private static final long BUYER = 21L;
    private static final long MERCHANT = 11L;
    private static final long OWNER = 31L;
    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");

    private InMemoryCarts carts;
    private InMemoryProducts products;
    private MerchantStorageStub merchants;
    private InMemoryProductDiscounts discounts;
    private CartService service;

    @BeforeEach
    void setUp() {
        carts = new InMemoryCarts();
        products = new InMemoryProducts();
        merchants = new MerchantStorageStub(MERCHANT, OWNER);
        discounts = new InMemoryProductDiscounts();
        service = serviceFor(merchants);
    }

    private CartService serviceFor(MerchantStorageStub shops) {
        return new CartService(carts, products, shops.directory(), shops.salePolicy(),
                discounts.service(products, shops, Clock.fixed(NOW, ZoneOffset.UTC)));
    }

    /** 落一件在售商品，返回其唯一规格的 id。 */
    private long listedSku(String title, Integer stockQuantity) {
        Product product = Product.draft(MERCHANT,
                new ProductListing(title, null, null, null, null), ProductMedia.empty());
        product.addSku(ProductSku.create(null, "标准款",
                new SkuPricing(new BigDecimal("39.90"), null, null), stockQuantity, 0, null));
        product.submitForListing(false, NOW);
        return products.seed(product).skus().getFirst().id();
    }

    // ------------------------------------------------------------------
    // 加购
    // ------------------------------------------------------------------

    @Test
    void eachLineCarriesTheShopsAvatarForTheGroupHeader() {
        // 购物车按店分组，组头画店铺头像：名片随条目下发，前端不必再查一次店铺
        merchants.save(merchants.merchant()
                .withProfile(MerchantStorageStub.DISPLAY_NAME, null, "https://cdn.example.com/shop.png"));
        long skuId = listedSku("亚克力立牌", 100);

        CartService.CartItemView line = service.add(BUYER, skuId, 1);

        assertThat(line.merchantAvatarUrl()).isEqualTo("https://cdn.example.com/shop.png");
        assertThat(service.list(BUYER).getFirst().merchantAvatarUrl()).isEqualTo("https://cdn.example.com/shop.png");
    }

    @Test
    void theCartShowsTheProductDiscountPriceWhileTheSaleRuns() {
        long skuId = listedSku("亚克力立牌", 100);
        long productId = service.add(BUYER, skuId, 1).productId();
        discounts.save(new ProductDiscount(productId, null, new BigDecimal("0.80"), NOW.minusSeconds(60), NOW.plusSeconds(3600)));

        // 购物车里显示的就是结算会收的：39.90 × 0.8
        assertThat(service.list(BUYER).getFirst().priceAmount()).isEqualByComparingTo("31.92");
    }

    @Test
    void addingTheSameSkuMergesIntoOneLine() {
        long skuId = listedSku("亚克力立牌", 100);

        service.add(BUYER, skuId, 1);
        CartService.CartItemView merged = service.add(BUYER, skuId, 2);

        // (user, sku) 只有一行：重复加购是数量合并，不是堆出两行
        assertThat(carts.findByUser(BUYER)).hasSize(1);
        assertThat(merged.quantity()).isEqualTo(3);
        assertThat(merged.available()).isTrue();
        assertThat(merged.merchantName()).isEqualTo(MerchantStorageStub.DISPLAY_NAME);
    }

    @Test
    void aShopkeeperCannotPutTheirOwnGoodsInTheCart() {
        long skuId = listedSku("亚克力立牌", 100);

        // 结算时必然被拒的东西，放进购物车只是白占一格
        assertThatThrownBy(() -> service.add(OWNER, skuId, 1))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
        assertThat(carts.findByUser(OWNER)).isEmpty();
    }

    @Test
    void goodsOfASuspendedShopCannotBeAdded() {
        MerchantStorageStub suspended = new MerchantStorageStub(MERCHANT, OWNER, MerchantStatus.SUSPENDED);
        CartService closedShop = serviceFor(suspended);
        long skuId = listedSku("亚克力立牌", 100);

        assertThatThrownBy(() -> closedShop.add(BUYER, skuId, 1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("暂停营业");
        assertThat(carts.findByUser(BUYER)).isEmpty();
    }

    @Test
    void addingAnUnknownSkuIsA404() {
        assertThatThrownBy(() -> service.add(BUYER, 999L, 1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("规格不存在");
    }

    // ------------------------------------------------------------------
    // 列表的可用性：现算，不锁价不锁库存
    // ------------------------------------------------------------------

    @Test
    void theListExplainsWhyAnItemCannotBeCheckedOut() {
        long fine = listedSku("正常的", 100);
        long outOfStock = listedSku("没货的", 1);
        long delisted = listedSku("被下架的", 100);
        service.add(BUYER, fine, 1);
        service.add(BUYER, outOfStock, 5); // 要 5 件但只剩 1 件
        service.add(BUYER, delisted, 1);
        // 下架它
        Product product = products.findBySkuId(delisted).orElseThrow();
        product.delistByMerchant();
        products.seed(product);

        List<CartService.CartItemView> views = service.list(BUYER);

        assertThat(views).hasSize(3);
        assertThat(views.get(0).available()).isTrue();
        assertThat(views.get(1).unavailableReason()).isEqualTo("库存不足");
        assertThat(views.get(1).maxQuantity()).isEqualTo(1);
        assertThat(service.changeQuantity(BUYER, views.get(1).itemId(), 1).available()).isTrue();
        assertThat(views.get(2).unavailableReason()).isEqualTo("商品已下架");
        assertThat(views.get(2).maxQuantity()).isZero();
        merchants.withShop(MERCHANT, OWNER, MerchantStatus.SUSPENDED);
        assertThat(service.list(BUYER)).allSatisfy(line -> {
            assertThat(line.available()).isFalse();
            assertThat(line.maxQuantity()).isZero();
        });
    }

    // ------------------------------------------------------------------
    // 改数量与删除
    // ------------------------------------------------------------------

    @Test
    void changingQuantityRequiresOwnership() {
        long skuId = listedSku("亚克力立牌", 100);
        CartItem item = carts.save(CartItem.create(99L, skuId, 1));

        // 拿别人的条目 id 改数量：404，而不是动别人的购物车
        assertThatThrownBy(() -> service.changeQuantity(BUYER, item.id(), 5))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("购物车条目不存在");
    }

    @Test
    void removingOnlyTouchesMyOwnItems() {
        long skuId = listedSku("亚克力立牌", 100);
        CartItem mine = carts.save(CartItem.create(BUYER, skuId, 1));
        CartItem notMine = carts.save(CartItem.create(99L, skuId, 1));

        service.remove(BUYER, List.of(mine.id(), notMine.id()));

        // 归属与 id 一起成立才删：别人的条目还在
        assertThat(carts.findByUser(BUYER)).isEmpty();
        assertThat(carts.findByUser(99L)).hasSize(1);
    }

    // ------------------------------------------------------------------
    // 并发只读扇出、空购物车短路与事务注解
    // ------------------------------------------------------------------

    @Test
    void listRunsMerchantAndDiscountHydrationConcurrentlyAndMatchesSequentialOutput() {
        long skuId = listedSku("亚克力立牌", 100);
        long productId = service.add(BUYER, skuId, 2).productId();
        discounts.save(new ProductDiscount(productId, "限时折扣", new BigDecimal("0.80"),
                NOW.minusSeconds(60), NOW.plusSeconds(3600)));

        List<CartService.CartItemView> sequential = service.list(BUYER);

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
            CartService parallel = new CartService(carts, products, concurrentMerchants, merchants.salePolicy(),
                    concurrentDiscounts, RuntimeSettingsProvider.DEFAULTS, executor);

            List<CartService.CartItemView> parallelResult = parallel.list(BUYER);

            assertThat(parallelResult).isEqualTo(sequential);
            assertThat(threads).hasSize(2).allSatisfy(name -> assertThat(name).startsWith("storefront-read-"));
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void listShortCircuitsEmptyCartWithoutSchedulingWorkerTasks() {
        ProductPersistencePort mockProducts = mock(ProductPersistencePort.class);
        MerchantDirectory mockMerchants = mock(MerchantDirectory.class);
        ProductDiscountService mockDiscounts = mock(ProductDiscountService.class);
        Executor rejectingExecutor = command -> {
            throw new AssertionError("Empty cart must not schedule worker tasks");
        };

        CartService parallel = new CartService(carts, mockProducts, mockMerchants, merchants.salePolicy(),
                mockDiscounts, RuntimeSettingsProvider.DEFAULTS, rejectingExecutor);

        assertThat(parallel.list(BUYER)).isEmpty();
        verify(mockProducts, never()).findPurchaseSkus(anyCollection());
        verify(mockMerchants, never()).summariesOf(anyCollection());
        verify(mockDiscounts, never()).activeDiscountsOf(anyCollection());
    }

    @Test
    void listPropagatesBusinessExceptionFromParallelRead() {
        long skuId = listedSku("亚克力立牌", 100);
        service.add(BUYER, skuId, 1);

        MerchantDirectory failingMerchants = mock(MerchantDirectory.class);
        when(failingMerchants.summariesOf(anyCollection()))
                .thenThrow(new BusinessException(503, "commerce.merchant.unavailable", "店铺服务暂不可用"));
        ProductDiscountService realDiscounts = discounts.service(products, merchants, Clock.fixed(NOW, ZoneOffset.UTC));

        ExecutorService executor = new StorefrontReadExecutorConfig().storefrontReadExecutor(6, 16);
        try {
            CartService parallel = new CartService(carts, products, failingMerchants, merchants.salePolicy(),
                    realDiscounts, RuntimeSettingsProvider.DEFAULTS, executor);

            assertThatThrownBy(() -> parallel.list(BUYER))
                    .isInstanceOfSatisfying(BusinessException.class, e -> {
                        assertThat(e.getStatus()).isEqualTo(503);
                        assertThat(e.getMessageKey()).isEqualTo("commerce.merchant.unavailable");
                    });
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void listHasNoOuterTransactionalAnnotationWhileWriteMethodsRemainTransactional() throws NoSuchMethodException {
        assertThat(CartService.class.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(CartService.class.getMethod("list", long.class).isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(CartService.class.getMethod("add", long.class, long.class, int.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
        assertThat(CartService.class.getMethod("changeQuantity", long.class, long.class, int.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
        assertThat(CartService.class.getMethod("remove", long.class, List.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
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
