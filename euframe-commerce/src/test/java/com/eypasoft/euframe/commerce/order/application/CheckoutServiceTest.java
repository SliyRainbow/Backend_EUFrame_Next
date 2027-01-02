package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.product.application.port.out.StockPort;
import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.merchant.application.InMemoryShippingPolicies;
import com.eypasoft.euframe.commerce.merchant.application.InMemorySpendDiscounts;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.merchant.domain.ShippingPolicy;
import com.eypasoft.euframe.commerce.merchant.domain.SpendDiscount;
import com.eypasoft.euframe.commerce.order.domain.CartItem;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShippingAddress;
import com.eypasoft.euframe.commerce.product.application.InMemoryProductDiscounts;
import com.eypasoft.euframe.commerce.product.application.InMemoryProducts;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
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
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CheckoutServiceTest {

    private static final long BUYER = 21L;
    private static final long MERCHANT_A = 11L;
    private static final long MERCHANT_B = 12L;
    private static final long SHOPKEEPER_A = 31L;
    private static final long SHOPKEEPER_B = 32L;
    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");

    private InMemoryCarts carts;
    private InMemoryOrders orders;
    private InMemoryProducts products;
    private InMemoryStock stock;
    private InMemoryShippingAddresses addresses;
    private InMemoryShippingPolicies shippingPolicies;
    private InMemorySpendDiscounts spendDiscounts;
    private InMemoryProductDiscounts discounts;
    private RuntimeSettingsProvider settings;
    private CheckoutService service;

    @BeforeEach
    void setUp() {
        carts = new InMemoryCarts();
        orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));
        products = new InMemoryProducts();
        stock = new InMemoryStock();
        addresses = new InMemoryShippingAddresses();
        shippingPolicies = new InMemoryShippingPolicies();
        spendDiscounts = new InMemorySpendDiscounts();
        discounts = new InMemoryProductDiscounts();
        // 本文件的商品都是实物，结算要用到默认地址；测「没有地址会怎样」的用例自己清掉它
        addresses.save(ShippingAddress.create(BUYER, OrderTestFixtures.consignee(), true));
        settings = mock(RuntimeSettingsProvider.class);
        when(settings.mallEnabled()).thenReturn(true);
        when(settings.allowPointsPayment()).thenReturn(true);
        service = serviceFor(new MerchantStorageStub(MERCHANT_A, SHOPKEEPER_A).withShop(MERCHANT_B, SHOPKEEPER_B));
    }

    private CheckoutService serviceFor(MerchantStorageStub merchants) {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        return new CheckoutService(carts, orders, products, stock, merchants.salePolicy(),
                shippingPolicies.service(merchants), spendDiscounts.service(merchants, clock),
                discounts.service(products, merchants, clock), addresses, settings, clock);
    }

    private long productOf(long skuId) {
        return products.findBySkuId(skuId).orElseThrow().id();
    }

    private static SpendDiscount.Tier tier(String threshold, String discount) {
        return new SpendDiscount.Tier(new BigDecimal(threshold), new BigDecimal(discount));
    }

    private static ProductDiscount productDiscount(long productId, String rate, Instant startsAt, Instant endsAt) {
        return new ProductDiscount(productId, null, new BigDecimal(rate), startsAt, endsAt);
    }

    /** 落一件在售商品，带一条指定价格与库存的规格。返回规格 id。 */
    private long listedSku(long merchantId, String title, String cash, Long points, Integer stockQuantity) {
        Product product = Product.draft(merchantId,
                new ProductListing(title, null, null, null, null), ProductMedia.empty());
        product.addSku(ProductSku.create(null, "标准款",
                new SkuPricing(cash == null ? null : new BigDecimal(cash), points, null),
                stockQuantity, 0, null));
        product.submitForListing(false, NOW);
        Product saved = products.seed(product);
        long skuId = saved.skus().getFirst().id();
        stock.setStock(skuId, stockQuantity);
        return skuId;
    }

    // ------------------------------------------------------------------
    // 拆单与快照
    // ------------------------------------------------------------------

    @Test
    void checkoutSplitsOneOrderPerMerchantWithSnapshotLines() {
        long skuA = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);
        long skuB = listedSku(MERCHANT_B, "金属徽章", null, 500L, 100);

        List<ShopOrder> created = service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuA, 2), new CheckoutService.Item(skuB, 1)),
                null, null, "key-1", null);

        assertThat(created).hasSize(2);
        ShopOrder first = created.get(0);
        assertThat(first.merchantId()).isEqualTo(MERCHANT_A);
        assertThat(first.totalAmount()).isEqualByComparingTo("79.80");
        assertThat(first.status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        // 行上是成交快照：标题、单价、数量都在
        assertThat(first.lines().getFirst().productTitle()).isEqualTo("亚克力立牌");
        assertThat(first.lines().getFirst().unitPriceAmount()).isEqualByComparingTo("39.90");
        // 开单事件留痕
        assertThat(orders.findEvents(first.id())).singleElement()
                .satisfies(event -> {
                    assertThat(event.from()).isNull();
                    assertThat(event.to()).isEqualTo(OrderStatus.PENDING_PAYMENT);
                });
        // 库存按数量扣了
        assertThat(stock.stockOf(skuA)).isEqualTo(98);
    }

    // ------------------------------------------------------------------
    // 运费与报价
    // ------------------------------------------------------------------

    @Test
    void eachOrderCarriesItsShopsShippingInItsTotal() {
        // A 店：8 元或 80 积分，商品满 99 元包邮；B 店没设运费（包邮）
        shippingPolicies.save(MERCHANT_A, new ShippingPolicy(new BigDecimal("8"), 80L, new BigDecimal("99"), null));
        long skuA = listedSku(MERCHANT_A, "亚克力立牌", "39.90", 400L, 100);
        long skuB = listedSku(MERCHANT_B, "金属徽章", "12.00", null, 100);

        List<ShopOrder> created = service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuA, 2), new CheckoutService.Item(skuB, 1)), null, null, "key-ship", null);

        ShopOrder shopA = created.get(0);
        assertThat(shopA.shippingAmount()).isEqualByComparingTo("8.00");
        assertThat(shopA.shippingPoints()).isEqualTo(80L);
        assertThat(shopA.totalAmount()).isEqualByComparingTo("87.80");
        assertThat(shopA.totalPoints()).isEqualTo(880L);
        ShopOrder shopB = created.get(1);
        assertThat(shopB.shippingAmount()).isEqualByComparingTo("0");
        assertThat(shopB.totalAmount()).isEqualByComparingTo("12.00");

        // 商品满 99 元：现金运费免了；积分没设门槛，照收
        long pricey = listedSku(MERCHANT_A, "大号抱枕", "99.00", 990L, 100);
        ShopOrder waived = service.checkout(BUYER, List.of(new CheckoutService.Item(pricey, 1)), null, null,
                "key-waived", null).getFirst();
        assertThat(waived.shippingAmount()).isEqualByComparingTo("0");
        assertThat(waived.totalAmount()).isEqualByComparingTo("99.00");
        assertThat(waived.totalPoints()).isEqualTo(1070L);
    }

    @Test
    void aQuoteShowsWhatTheCheckoutWillChargeWithoutTakingStockOrCreatingOrders() {
        shippingPolicies.save(MERCHANT_A, new ShippingPolicy(new BigDecimal("8"), 0L, new BigDecimal("99"), null));
        long cashOnly = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);
        long pointsOnly = listedSku(MERCHANT_B, "限定徽章", null, 500L, 100);
        List<CheckoutService.Item> items = List.of(new CheckoutService.Item(cashOnly, 2),
                new CheckoutService.Item(pointsOnly, 1));

        List<CheckoutService.OrderQuote> quote = service.quote(BUYER, items, null);

        assertThat(quote).hasSize(2);
        CheckoutService.OrderQuote shopA = quote.get(0);
        assertThat(shopA.merchantId()).isEqualTo(MERCHANT_A);
        assertThat(shopA.cashPayable()).isTrue();
        assertThat(shopA.pointsPayable()).isFalse();
        assertThat(shopA.goodsAmount()).isEqualByComparingTo("79.80");
        assertThat(shopA.shippingAmount()).isEqualByComparingTo("8.00");
        assertThat(shopA.totalAmount()).isEqualByComparingTo("87.80");
        // 「再买多少包邮」的提示要用到门槛
        assertThat(shopA.freeShippingOverAmount()).isEqualByComparingTo("99.00");
        assertThat(quote.get(1).pointsPayable()).isTrue();
        assertThat(quote.get(1).cashPayable()).isFalse();
        assertThat(quote.get(1).totalPoints()).isEqualTo(500L);
        // 报价不扣库存、不建单
        assertThat(stock.stockOf(cashOnly)).isEqualTo(100);
        assertThat(orders.findAll(null, new PageWindow(0, 20)).content()).isEmpty();

        // 报给买家的就是下单时收的
        List<ShopOrder> created = service.checkout(BUYER, items, null, null, "key-quote", null);
        assertThat(created.get(0).totalAmount()).isEqualByComparingTo(shopA.totalAmount());
        assertThat(created.get(1).totalPoints()).isEqualTo(quote.get(1).totalPoints());
    }

    // ------------------------------------------------------------------
    // 促销：限时折扣与满减
    // ------------------------------------------------------------------

    @Test
    void ongoingPointsDiscountsRespectProductScopeAndPreservePastOrderPricesAfterCancellation() {
        long discounted = listedSku(MERCHANT_A, "长期折扣钥匙扣", null, 998L, 100);
        long regular = listedSku(MERCHANT_A, "其他商品", null, 1000L, 100);
        long productId = productOf(discounted);
        discounts.save(new ProductDiscount(productId, "消费立减", new BigDecimal("0.50"), NOW.minus(366, ChronoUnit.DAYS), null));
        var items = List.of(new CheckoutService.Item(discounted, 2), new CheckoutService.Item(regular, 1));
        var quote = service.quote(BUYER, items, null).getFirst();
        assertThat(quote.totalPoints()).isEqualTo(1998L);
        ShopOrder placed = service.checkout(BUYER, items, null, null, "ongoing-discount", null).getFirst();
        assertThat(placed.totalPoints()).isEqualTo(quote.totalPoints());
        assertThat(placed.lines()).filteredOn(line -> line.skuId() == discounted)
                .singleElement().satisfies(line -> assertThat(line.unitPricePoints()).isEqualTo(499L));
        discounts.deleteByProduct(productId);
        assertThat(service.quote(BUYER, items, null).getFirst().totalPoints()).isEqualTo(2996L);
        assertThat(placed.totalPoints()).isEqualTo(1998L);
        assertThat(products.findBySkuId(discounted).orElseThrow().skus().getFirst().pricing().points()).isEqualTo(998L);
    }

    @Test
    void aRunningProductDiscountPricesTheLinesAndTheQuoteAlike() {
        long skuId = listedSku(MERCHANT_A, "亚克力立牌", "39.90", 400L, 100);
        discounts.save(productDiscount(productOf(skuId), "0.80", NOW.minus(1, ChronoUnit.HOURS), NOW.plus(1, ChronoUnit.DAYS)));
        List<CheckoutService.Item> items = List.of(new CheckoutService.Item(skuId, 2));

        CheckoutService.OrderQuote quote = service.quote(BUYER, items, null).getFirst();
        ShopOrder order = service.checkout(BUYER, items, null, null, "key-flash", null).getFirst();

        // 39.90 × 0.8 = 31.92、400 × 0.8 = 320：行上快照的就是折后单价，折扣结束也不影响这张单
        assertThat(quote.lines()).singleElement().satisfies(line -> {
            assertThat(line.skuId()).isEqualTo(skuId);
            assertThat(line.unitPriceAmount()).isEqualByComparingTo("31.92");
            assertThat(line.unitPricePoints()).isEqualTo(320L);
            assertThat(line.quantity()).isEqualTo(2);
        });
        assertThat(order.lines().getFirst().unitPriceAmount()).isEqualByComparingTo("31.92");
        assertThat(order.lines().getFirst().unitPricePoints()).isEqualTo(320L);
        assertThat(order.totalAmount()).isEqualByComparingTo("63.84");
        assertThat(order.totalPoints()).isEqualTo(640L);
        assertThat(quote.totalAmount()).isEqualByComparingTo(order.totalAmount());
        assertThat(quote.totalPoints()).isEqualTo(order.totalPoints());
    }

    @Test
    void aProductDiscountOutsideItsWindowLeavesTheRegularPrice() {
        long upcoming = listedSku(MERCHANT_A, "还没开始的", "39.90", null, 100);
        long ended = listedSku(MERCHANT_A, "刚刚结束的", "20.00", null, 100);
        discounts.save(productDiscount(productOf(upcoming), "0.50", NOW.plus(1, ChronoUnit.HOURS), NOW.plus(1, ChronoUnit.DAYS)));
        // 结束那一刻起就不算了：[开始, 结束)
        discounts.save(productDiscount(productOf(ended), "0.50", NOW.minus(1, ChronoUnit.DAYS), NOW));

        ShopOrder order = service.checkout(BUYER, List.of(new CheckoutService.Item(upcoming, 1),
                new CheckoutService.Item(ended, 1)), null, null, "key-window", null).getFirst();

        assertThat(order.totalAmount()).isEqualByComparingTo("59.90");
    }

    @Test
    void theSpendDiscountTakesTheHighestTierReachedOffTheCashTotal() {
        spendDiscounts.save(MERCHANT_A, new SpendDiscount(List.of(tier("100", "15"), tier("50", "5")), null, null));
        long skuId = listedSku(MERCHANT_A, "亚克力立牌", "39.90", 400L, 100);

        ShopOrder two = service.checkout(BUYER, List.of(new CheckoutService.Item(skuId, 2)), null, null, "key-50", null)
                .getFirst();
        ShopOrder three = service.checkout(BUYER, List.of(new CheckoutService.Item(skuId, 3)), null, null, "key-100", null)
                .getFirst();
        ShopOrder one = service.checkout(BUYER, List.of(new CheckoutService.Item(skuId, 1)), null, null, "key-0", null)
                .getFirst();

        // 79.80 够得着「满 50 减 5」，119.70 够得着「满 100 减 15」，39.90 哪档都够不着
        assertThat(two.discountAmount()).isEqualByComparingTo("5.00");
        assertThat(two.totalAmount()).isEqualByComparingTo("74.80");
        assertThat(three.discountAmount()).isEqualByComparingTo("15.00");
        assertThat(three.totalAmount()).isEqualByComparingTo("104.70");
        assertThat(one.discountAmount()).isEqualByComparingTo("0");
        // 满减只减现金：积分照原价
        assertThat(three.totalPoints()).isEqualTo(1200L);
    }

    @Test
    void noSpendDiscountForAPointsOnlyOrderOrOutsideTheCampaign() {
        spendDiscounts.save(MERCHANT_A, new SpendDiscount(List.of(tier("10", "1")), NOW.plus(1, ChronoUnit.HOURS), null));
        spendDiscounts.save(MERCHANT_B, new SpendDiscount(List.of(tier("10", "1")), null, null));
        long notYet = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);
        long pointsOnly = listedSku(MERCHANT_B, "限定徽章", null, 500L, 100);

        List<ShopOrder> created = service.checkout(BUYER, List.of(new CheckoutService.Item(notYet, 1),
                new CheckoutService.Item(pointsOnly, 1)), null, null, "key-none", null);

        assertThat(created.get(0).discountAmount()).isEqualByComparingTo("0");
        assertThat(created.get(0).totalAmount()).isEqualByComparingTo("39.90");
        assertThat(created.get(1).discountAmount()).isEqualByComparingTo("0");
        assertThat(created.get(1).totalPoints()).isEqualTo(500L);
    }

    @Test
    void freeShippingIsJudgedOnTheGoodsAfterTheDiscount() {
        // 满 99 包邮、满 100 减 10：104 元的商品减到 94，不够包邮
        shippingPolicies.save(MERCHANT_A, new ShippingPolicy(new BigDecimal("8"), 0L, new BigDecimal("99"), null));
        spendDiscounts.save(MERCHANT_A, new SpendDiscount(List.of(tier("100", "10")), null, null));
        long skuId = listedSku(MERCHANT_A, "大号抱枕", "52.00", null, 100);
        List<CheckoutService.Item> items = List.of(new CheckoutService.Item(skuId, 2));

        CheckoutService.OrderQuote quote = service.quote(BUYER, items, null).getFirst();
        ShopOrder order = service.checkout(BUYER, items, null, null, "key-free", null).getFirst();

        assertThat(quote.goodsAmount()).isEqualByComparingTo("104.00");
        assertThat(quote.discountAmount()).isEqualByComparingTo("10.00");
        assertThat(quote.shippingAmount()).isEqualByComparingTo("8.00");
        assertThat(quote.totalAmount()).isEqualByComparingTo("102.00");
        assertThat(order.discountAmount()).isEqualByComparingTo(quote.discountAmount());
        assertThat(order.shippingAmount()).isEqualByComparingTo(quote.shippingAmount());
        assertThat(order.totalAmount()).isEqualByComparingTo(quote.totalAmount());
    }

    @Test
    void theSpendDiscountThresholdCountsTheProductDiscountPrice() {
        spendDiscounts.save(MERCHANT_A, new SpendDiscount(List.of(tier("100", "10")), null, null));
        long skuId = listedSku(MERCHANT_A, "大号抱枕", "60.00", null, 100);
        discounts.save(productDiscount(productOf(skuId), "0.80", NOW.minus(1, ChronoUnit.HOURS), NOW.plus(1, ChronoUnit.DAYS)));

        ShopOrder order = service.checkout(BUYER, List.of(new CheckoutService.Item(skuId, 2)), null, null,
                "key-both", null).getFirst();

        // 原价 120、折后 96：门槛按实际要付的商品金额判断，够不着「满 100」
        assertThat(order.totalAmount()).isEqualByComparingTo("96.00");
        assertThat(order.discountAmount()).isEqualByComparingTo("0");
    }

    @Test
    void anOrderIsRefusedWhenThePriceMovedAfterTheBuyerConfirmedIt() {
        long skuId = listedSku(MERCHANT_A, "亚克力立牌", "39.90", 400L, 100);
        List<CheckoutService.Item> items = List.of(new CheckoutService.Item(skuId, 2));
        CheckoutService.OrderQuote seen = service.quote(BUYER, items, null).getFirst();
        List<CheckoutService.ConfirmedTotal> confirmed = List.of(new CheckoutService.ConfirmedTotal(MERCHANT_A,
                seen.totalAmount(), seen.totalPoints()));

        // 买家看完报价，限时折扣开始了：按新价直接扣款就与买家确认过的不符
        discounts.save(productDiscount(productOf(skuId), "0.80", NOW.minus(1, ChronoUnit.HOURS), NOW.plus(1, ChronoUnit.DAYS)));
        assertThatThrownBy(() -> service.checkout(BUYER, items, null, null, "key-moved", confirmed))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getMessageKey()).isEqualTo("commerce.order.price_changed");
                });
        // 什么都没动：库存还在、没有建单
        assertThat(stock.stockOf(skuId)).isEqualTo(100);
        assertThat(orders.findAll(null, new PageWindow(0, 20)).content()).isEmpty();

        // 按新报价确认后照常下单
        CheckoutService.OrderQuote fresh = service.quote(BUYER, items, null).getFirst();
        ShopOrder order = service.checkout(BUYER, items, null, null, "key-moved-2", List.of(
                new CheckoutService.ConfirmedTotal(MERCHANT_A, fresh.totalAmount(), fresh.totalPoints()))).getFirst();
        assertThat(order.totalAmount()).isEqualByComparingTo("63.84");
    }

    @Test
    void confirmedTotalsMustCoverEveryOrderExactly() {
        long skuA = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);
        long skuB = listedSku(MERCHANT_B, "金属徽章", "12.00", null, 100);
        List<CheckoutService.Item> items = List.of(new CheckoutService.Item(skuA, 1), new CheckoutService.Item(skuB, 1));
        CheckoutService.ConfirmedTotal shopA = new CheckoutService.ConfirmedTotal(MERCHANT_A, new BigDecimal("39.90"), 0L);
        CheckoutService.ConfirmedTotal shopB = new CheckoutService.ConfirmedTotal(MERCHANT_B, new BigDecimal("12.00"), 0L);

        // 少确认一张、同一张确认两次、积分对不上，都不算确认过
        for (List<CheckoutService.ConfirmedTotal> partial : List.of(List.of(shopA), List.of(shopA, shopA),
                List.of(shopA, new CheckoutService.ConfirmedTotal(MERCHANT_B, new BigDecimal("12.00"), 5L)))) {
            assertThatThrownBy(() -> service.checkout(BUYER, items, null, null, "key-partial", partial))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getMessageKey()).isEqualTo("commerce.order.price_changed"));
        }
        // 金额写法不同（12 与 12.00）不算变动
        assertThat(service.checkout(BUYER, items, null, null, "key-exact", List.of(shopB,
                new CheckoutService.ConfirmedTotal(MERCHANT_A, new BigDecimal("39.9"), 0L)))).hasSize(2);
    }

    @Test
    void aQuoteChecksWhatTheCheckoutWouldCheck() {
        long scarce = listedSku(MERCHANT_A, "只剩一件的", "9.90", null, 1);

        assertThatThrownBy(() -> service.quote(BUYER, List.of(), null)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能为空");
        assertThatThrownBy(() -> service.quote(BUYER, List.of(new CheckoutService.Item(scarce, 2)), null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("库存不足");
        // 店主不能买自己店里的东西
        assertThatThrownBy(() -> service.quote(SHOPKEEPER_A, List.of(new CheckoutService.Item(scarce, 1)), null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsMixedSourcesBeforeReservingStockOrRemovingCartItems() {
        long directSku = listedSku(MERCHANT_A, "直购商品", "5.00", null, 2);
        long cartSku = listedSku(MERCHANT_B, "购物车商品", "3.00", null, 2);
        CartItem cartItem = carts.save(CartItem.create(BUYER, cartSku, 1));
        var items = List.of(new CheckoutService.Item(directSku, 1));
        var cartIds = List.of(cartItem.id());

        assertThatThrownBy(() -> service.quote(BUYER, items, cartIds))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> service.checkout(BUYER, items, cartIds, null, "mixed", null))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(400));
        assertThat(orders.findByBuyerAndIdempotencyKey(BUYER, "mixed")).isEmpty();
        assertThat(carts.findByUser(BUYER)).extracting(CartItem::id).containsExactly(cartItem.id());
        assertThat(stock.stockOf(directSku)).isEqualTo(2);
        assertThat(stock.stockOf(cartSku)).isEqualTo(2);
    }

    @Test
    void checkoutFromTheCartClearsTheOrderedItems() {
        long skuId = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);
        CartItem item = carts.save(CartItem.create(BUYER, skuId, 1));

        List<ShopOrder> created = service.checkout(BUYER, null, List.of(item.id()), null, "key-2", null);

        assertThat(created).hasSize(1);
        assertThat(carts.findByUser(BUYER)).isEmpty();
    }

    // ------------------------------------------------------------------
    // 校验与回滚
    // ------------------------------------------------------------------

    @Test
    void runningOutOfStockRollsBackTheWholeCheckout() {
        long skuA = listedSku(MERCHANT_A, "充足的", "39.90", null, 100);
        long skuB = listedSku(MERCHANT_B, "只剩一件的", "9.90", null, 1);

        // 第二件要 2 个但只剩 1 个：整组回滚，第一件也不能被扣
        assertThatThrownBy(() -> service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuA, 1), new CheckoutService.Item(skuB, 2)),
                null, null, "key-3", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("库存不足");
        assertThat(stock.stockOf(skuA)).isEqualTo(100);
        assertThat(orders.findByBuyer(BUYER, null, new com.eypasoft.euframe.common.model.PageWindow(0, 20))
                .content()).isEmpty();
    }

    @Test
    void delistedProductsAndInactiveSkusAreRejected() {
        long skuId = listedSku(MERCHANT_A, "在售的", "39.90", null, 100);
        // 下架它
        Product product = products.findBySkuId(skuId).orElseThrow();
        product.delistByMerchant();
        products.seed(product);

        assertThatThrownBy(() -> service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuId, 1)), null, null, "key-4", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已不在售");
    }

    @Test
    void emptyCheckoutAndSomeoneElsesCartItemAreRejected() {
        assertThatThrownBy(() -> service.checkout(BUYER, null, null, null, "key-5", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能为空");

        long skuId = listedSku(MERCHANT_A, "在售的", "39.90", null, 100);
        CartItem notMine = carts.save(CartItem.create(99L, skuId, 1));
        // 拿别人的购物车条目结算：404，而不是替别人下单
        assertThatThrownBy(() -> service.checkout(BUYER, null, List.of(notMine.id()), null, "key-6", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("购物车条目不存在");
    }

    // ------------------------------------------------------------------
    // 幂等
    // ------------------------------------------------------------------

    @Test
    void retryingWithTheSameIdempotencyKeyReplaysTheSameOrder() {
        long skuId = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);

        List<ShopOrder> first = service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuId, 1)), null, null, "key-7", null);
        List<ShopOrder> replayed = service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuId, 1)), null, null, "key-7", null);

        // 网络重试/双击带着同一个键回来：返回已建的那张单，库存只扣一次
        assertThat(replayed).hasSize(1);
        assertThat(replayed.getFirst().id()).isEqualTo(first.getFirst().id());
        assertThatThrownBy(() -> service.checkout(BUYER, List.of(new CheckoutService.Item(skuId, 2)), null, null, "key-7", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("幂等键");
        assertThat(stock.stockOf(skuId)).isEqualTo(99);
    }

    @Test
    void retryingAMultiMerchantCheckoutReplaysEveryOrderOfIt() {
        long skuA = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);
        long skuB = listedSku(MERCHANT_B, "金属徽章", null, 500L, 100);
        List<CheckoutService.Item> items =
                List.of(new CheckoutService.Item(skuA, 1), new CheckoutService.Item(skuB, 1));

        // 两家店拆成两张单、共用一个键（替身照真库复刻了 (买家, 键, 商户) 唯一，V62 之前这里就会撞键）
        List<ShopOrder> first = service.checkout(BUYER, items, null, null, "key-8", null);
        List<ShopOrder> replayed = service.checkout(BUYER, items, null, null, "key-8", null);

        // 回放要取回整批：只回一张的话，买家会以为另一家店的单没下成而再下一次
        assertThat(first).hasSize(2);
        assertThat(replayed).extracting(ShopOrder::id)
                .containsExactlyElementsOf(first.stream().map(ShopOrder::id).toList());
        assertThat(stock.stockOf(skuA)).isEqualTo(99);
        assertThat(stock.stockOf(skuB)).isEqualTo(99);
    }

    @Test
    void checkoutRequiresTheMallToBeOpen() {
        when(settings.mallEnabled()).thenReturn(false);
        long skuId = listedSku(MERCHANT_A, "在售的", "39.90", null, 100);

        assertThatThrownBy(() -> service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuId, 1)), null, null, "key-8", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("暂未开放");
    }

    // ------------------------------------------------------------------
    // 收货地址
    // ------------------------------------------------------------------

    @Test
    void aPhysicalCheckoutSnapshotsTheChosenAddressOntoEveryOrder() {
        long skuA = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);
        long skuB = listedSku(MERCHANT_B, "帆布包", "59.00", null, 100);
        long addressId = addresses.save(ShippingAddress.create(BUYER,
                new Consignee("赫星", "13900000000", "北京市", "北京市", "朝阳区", "建国路 1 号", null),
                false)).id();

        List<ShopOrder> created = service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuA, 1), new CheckoutService.Item(skuB, 1)),
                null, addressId, "key-addr-1", null);

        // 跨商户拆出的每张单都送往同一个地址，且带的是选中的那个而不是默认的那个
        assertThat(created).hasSize(2);
        assertThat(created).allSatisfy(order -> {
            assertThat(order.shipment().consignee().name()).isEqualTo("赫星");
            assertThat(order.shipment().consignee().detail()).isEqualTo("建国路 1 号");
            // 还没发货
            assertThat(order.shipment().isShipped()).isFalse();
        });
    }

    @Test
    void omittingTheAddressFallsBackToTheDefaultOne() {
        long skuId = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);

        List<ShopOrder> created = service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuId, 1)), null, null, "key-addr-2", null);

        assertThat(created.getFirst().shipment().consignee().name())
                .isEqualTo(OrderTestFixtures.consignee().name());
    }

    @Test
    void aPhysicalCheckoutWithoutAnyAddressIsRejected() {
        addresses.deleteByIdAndUser(1L, BUYER);
        long skuId = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);

        assertThatThrownBy(() -> service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuId, 1)), null, null, "key-addr-3", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("收货地址");
        // 整组回滚：库存不能因为一次失败的结算被扣掉
        assertThat(stock.stockOf(skuId)).isEqualTo(100);
    }

    @Test
    void checkingOutWithSomeoneElsesAddressIsNotFound() {
        long skuId = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);
        long notMine = addresses.save(ShippingAddress.create(99L,
                OrderTestFixtures.consignee(), true)).id();

        // 404 而不是 403：区分开就等于确认「这个 id 存在，只是不属于你」
        assertThatThrownBy(() -> service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuId, 1)), null, notMine, "key-addr-4", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("收货地址不存在");
    }

    // ------------------------------------------------------------------
    // 店铺：在营业、且不是买家自己的
    // ------------------------------------------------------------------

    @Test
    void aShopkeeperCannotBuyFromTheirOwnShop() {
        addresses.save(ShippingAddress.create(SHOPKEEPER_A, OrderTestFixtures.consignee(), true));
        long skuId = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);

        // 自买自卖就是在给自家商品刷销量和好评
        assertThatThrownBy(() -> service.checkout(SHOPKEEPER_A,
                List.of(new CheckoutService.Item(skuId, 1)), null, null, "key-own", null))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
        assertThat(stock.stockOf(skuId)).isEqualTo(100);
    }

    @Test
    void aSuspendedShopTakesNoOrdersAndTheWholeCheckoutIsRejected() {
        CheckoutService withSuspendedShop = serviceFor(new MerchantStorageStub(MERCHANT_A, SHOPKEEPER_A)
                .withShop(MERCHANT_B, SHOPKEEPER_B, MerchantStatus.SUSPENDED));
        long skuA = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);
        long skuB = listedSku(MERCHANT_B, "帆布包", "59.00", null, 100);

        // 被平台停用的店不再接单；整组拒绝，营业中的那家也不扣库存
        assertThatThrownBy(() -> withSuspendedShop.checkout(BUYER,
                List.of(new CheckoutService.Item(skuA, 1), new CheckoutService.Item(skuB, 1)),
                null, null, "key-suspended", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("暂停营业");
        assertThat(stock.stockOf(skuA)).isEqualTo(100);
        assertThat(stock.stockOf(skuB)).isEqualTo(100);
    }

    // ------------------------------------------------------------------
    // 同一规格只成一行、数量与行数有上限
    // ------------------------------------------------------------------

    @Test
    void aRepeatedSkuBecomesOneLine() {
        long skuId = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);

        List<ShopOrder> created = service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuId, 1), new CheckoutService.Item(skuId, 2)),
                null, null, "key-merge", null);

        assertThat(created.getFirst().lines()).singleElement()
                .satisfies(line -> assertThat(line.quantity()).isEqualTo(3));
        assertThat(stock.stockOf(skuId)).isEqualTo(97);
    }

    @Test
    void splittingASkuAcrossLinesCannotBypassThePerSkuLimit() {
        long skuId = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);

        // 拆成两行各买 999 件，合起来就超过了单规格上限
        assertThatThrownBy(() -> service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuId, 999), new CheckoutService.Item(skuId, 999)),
                null, null, "key-split", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("最多购买");
        assertThat(stock.stockOf(skuId)).isEqualTo(100);
    }

    @Test
    void aCartItemListedTwiceIsOrderedOnce() {
        long skuId = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);
        CartItem item = carts.save(CartItem.create(BUYER, skuId, 2));

        // 同一条目算两次就是扣两次库存
        List<ShopOrder> created = service.checkout(BUYER, null, List.of(item.id(), item.id()), null, "key-dup", null);

        assertThat(created.getFirst().lines()).singleElement()
                .satisfies(line -> assertThat(line.quantity()).isEqualTo(2));
        assertThat(stock.stockOf(skuId)).isEqualTo(98);
    }

    @Test
    void tooManyLinesInOneCheckoutAreRejectedBeforeAnyLookup() {
        List<CheckoutService.Item> items = LongStream.rangeClosed(1, CheckoutService.MAX_LINES_PER_CHECKOUT + 1)
                .mapToObj(skuId -> new CheckoutService.Item(skuId, 1))
                .toList();

        assertThatThrownBy(() -> service.checkout(BUYER, items, null, null, "key-many", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("一次最多结算");
    }

    @Test
    void checkoutSnapshotsSkuImageFirstAndFallsBackToProductCoverOrGallery() {
        Product product = Product.draft(
                MERCHANT_A,
                new ProductListing("纪念挂件", null, null, "https://cdn.example.com/cover.png", null),
                new ProductMedia(List.of("https://cdn.example.com/gallery-1.png"), List.of()));
        product.addSku(ProductSku.create("SKU-IMG", "带规格图款", new SkuPricing(new BigDecimal("19.90"), null, null),
                50, 0, "https://cdn.example.com/sku-custom.png"));
        product.addSku(ProductSku.create("SKU-PLAIN", "无规格图款", new SkuPricing(new BigDecimal("19.90"), null, null),
                50, 1, null));
        product.submitForListing(false, NOW);
        Product saved = products.seed(product);
        long withImageSkuId = saved.skus().get(0).id();
        long withoutImageSkuId = saved.skus().get(1).id();
        stock.setStock(withImageSkuId, 50);
        stock.setStock(withoutImageSkuId, 50);

        ShopOrder order = service.checkout(
                BUYER,
                List.of(new CheckoutService.Item(withImageSkuId, 1), new CheckoutService.Item(withoutImageSkuId, 1)),
                null,
                null,
                "key-line-images",
                null).getFirst();

        assertThat(order.lines()).hasSize(2);
        assertThat(order.lines().get(0).imageUrl()).isEqualTo("https://cdn.example.com/sku-custom.png");
        assertThat(order.lines().get(1).imageUrl()).isEqualTo("https://cdn.example.com/cover.png");
    }

    @Test
    void multiSkuMultiMerchantCheckoutBatchesStockDeductionsOrderNoChecksAndEvents() {
        long skuA = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);
        long skuB = listedSku(MERCHANT_B, "金属徽章", "12.00", null, 100);
        long skuC = listedSku(MERCHANT_A, "挂件", "19.90", null, 100);
        assertThat(skuA).isLessThan(skuB).isLessThan(skuC);

        StockPort recordingStock = mock(StockPort.class);
        when(recordingStock.deductAll(any(), any())).thenAnswer(invocation -> {
            List<StockPort.StockDeduction> batch = invocation.getArgument(0);
            Instant at = invocation.getArgument(1);
            return stock.deductAll(batch, at);
        });
        OrderPersistencePort spyingOrders = spy(orders);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT_A, SHOPKEEPER_A).withShop(MERCHANT_B, SHOPKEEPER_B);
        CheckoutService batchedService = new CheckoutService(carts, spyingOrders, products, recordingStock,
                merchants.salePolicy(), shippingPolicies.service(merchants), spendDiscounts.service(merchants, clock),
                discounts.service(products, merchants, clock), addresses, settings, clock);

        // Pass SKUs in descending order: stock batch must still be sorted ascending while lines preserve input order
        List<ShopOrder> created = batchedService.checkout(BUYER,
                List.of(new CheckoutService.Item(skuC, 3), new CheckoutService.Item(skuB, 1),
                        new CheckoutService.Item(skuA, 2)),
                null, null, "key-batch-ops", null);

        assertThat(created).hasSize(2);
        assertThat(created.get(0).lines()).extracting(line -> line.skuId()).containsExactly(skuC, skuA);
        assertThat(created.get(1).lines()).extracting(line -> line.skuId()).containsExactly(skuB);
        assertThat(stock.stockOf(skuA)).isEqualTo(98);
        assertThat(stock.stockOf(skuB)).isEqualTo(99);
        assertThat(stock.stockOf(skuC)).isEqualTo(97);

        verify(recordingStock, times(1)).deductAll(List.of(
                new StockPort.StockDeduction(skuA, 2),
                new StockPort.StockDeduction(skuB, 1),
                new StockPort.StockDeduction(skuC, 3)), NOW);
        verify(recordingStock, never()).deduct(anyLong(), anyInt(), any());

        verify(spyingOrders, times(2)).existsByOrderNo(anyString());
        verify(spyingOrders, never()).findByOrderNo(anyString());

        verify(spyingOrders, times(1)).appendEvents(List.of(
                new OrderPersistencePort.NewOrderEvent(
                        created.get(0).id(), null, OrderStatus.PENDING_PAYMENT, OrderActor.BUYER, BUYER, null),
                new OrderPersistencePort.NewOrderEvent(
                        created.get(1).id(), null, OrderStatus.PENDING_PAYMENT, OrderActor.BUYER, BUYER, null)));
        assertThat(orders.findEvents(created.get(0).id())).singleElement()
                .satisfies(e -> assertThat(e.to()).isEqualTo(OrderStatus.PENDING_PAYMENT));
        assertThat(orders.findEvents(created.get(1).id())).singleElement()
                .satisfies(e -> assertThat(e.to()).isEqualTo(OrderStatus.PENDING_PAYMENT));
    }

    @Test
    void partialBatchStockFailureReportsFirstMissingSkuInAscendingOrderWith409() {
        long skuA = listedSku(MERCHANT_A, "第一件商品", "39.90", null, 10);
        long skuB = listedSku(MERCHANT_B, "第二件缺货商品", "12.00", null, 10);
        long skuC = listedSku(MERCHANT_B, "第三件也缺货商品", "15.00", null, 10);

        // Simulate concurrent depletion after requireCanBuy: only skuA succeeds in batch deduction
        StockPort partialStock = mock(StockPort.class);
        when(partialStock.deductAll(any(), any())).thenReturn(Set.of(skuA));
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT_A, SHOPKEEPER_A).withShop(MERCHANT_B, SHOPKEEPER_B);
        CheckoutService batchedService = new CheckoutService(carts, orders, products, partialStock,
                merchants.salePolicy(), shippingPolicies.service(merchants), spendDiscounts.service(merchants, clock),
                discounts.service(products, merchants, clock), addresses, settings, clock);

        assertThatThrownBy(() -> batchedService.checkout(BUYER,
                List.of(new CheckoutService.Item(skuC, 1), new CheckoutService.Item(skuB, 1),
                        new CheckoutService.Item(skuA, 1)),
                null, null, "key-partial-stock", null))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getMessageKey()).isEqualTo("commerce.order.stock_insufficient");
                    assertThat(e.getMessage()).isEqualTo("「第二件缺货商品」库存不足");
                });
        assertThat(orders.findAll(null, new PageWindow(0, 20)).content()).isEmpty();
    }

    @Test
    void orderNoCollisionRetriesUsingLightweightExistsByOrderNo() {
        long skuA = listedSku(MERCHANT_A, "亚克力立牌", "39.90", null, 100);
        OrderPersistencePort spyingOrders = spy(orders);
        when(spyingOrders.existsByOrderNo(anyString())).thenReturn(true, false);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT_A, SHOPKEEPER_A).withShop(MERCHANT_B, SHOPKEEPER_B);
        CheckoutService retryingService = new CheckoutService(carts, spyingOrders, products, stock,
                merchants.salePolicy(), shippingPolicies.service(merchants), spendDiscounts.service(merchants, clock),
                discounts.service(products, merchants, clock), addresses, settings, clock);

        List<ShopOrder> created = retryingService.checkout(BUYER,
                List.of(new CheckoutService.Item(skuA, 1)), null, null, "key-collision", null);

        assertThat(created).hasSize(1);
        verify(spyingOrders, times(2)).existsByOrderNo(anyString());
        verify(spyingOrders, never()).findByOrderNo(anyString());
    }

    @Test
    void multiMerchantMultiLineCheckoutBatchesSaveAllNewAndPreservesIdsShipmentsAndIdempotency() {
        shippingPolicies.save(MERCHANT_A, new ShippingPolicy(new BigDecimal("8.00"), 80L, new BigDecimal("200.00"), null));
        spendDiscounts.save(MERCHANT_A, new SpendDiscount(List.of(tier("50", "5")), null, null));
        long skuA1 = listedSku(MERCHANT_A, "亚克力立牌", "39.90", 400L, 100);
        long skuA2 = listedSku(MERCHANT_A, "挂件", "19.90", 200L, 100);
        long skuB1 = listedSku(MERCHANT_B, "金属徽章", null, 500L, 100);
        long addressId = addresses.save(ShippingAddress.create(BUYER,
                new Consignee("赫星", "13900000000", "北京市", "北京市", "朝阳区", "建国路 1 号", "100020"),
                false)).id();

        OrderPersistencePort spyingOrders = spy(orders);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT_A, SHOPKEEPER_A).withShop(MERCHANT_B, SHOPKEEPER_B);
        CheckoutService batchedService = new CheckoutService(carts, spyingOrders, products, stock,
                merchants.salePolicy(), shippingPolicies.service(merchants), spendDiscounts.service(merchants, clock),
                discounts.service(products, merchants, clock), addresses, settings, clock);

        List<CheckoutService.Item> items = List.of(
                new CheckoutService.Item(skuA1, 2),
                new CheckoutService.Item(skuB1, 1),
                new CheckoutService.Item(skuA2, 1));

        List<ShopOrder> created = batchedService.checkout(BUYER, items, null, addressId, "key-batch-save-all", null);

        assertThat(created).hasSize(2);
        verify(spyingOrders, times(1)).saveAllNew(org.mockito.ArgumentMatchers.argThat(batch ->
                batch.size() == 2
                        && batch.get(0).id() == ShopOrder.UNSAVED_ID
                        && batch.get(1).id() == ShopOrder.UNSAVED_ID));

        ShopOrder orderA = created.get(0);
        assertThat(orderA.id()).isPositive();
        assertThat(orderA.merchantId()).isEqualTo(MERCHANT_A);
        assertThat(orderA.discountAmount()).isEqualByComparingTo("5.00");
        assertThat(orderA.shippingAmount()).isEqualByComparingTo("8.00");
        assertThat(orderA.shippingPoints()).isEqualTo(80L);
        assertThat(orderA.totalAmount()).isEqualByComparingTo("102.70");
        assertThat(orderA.totalPoints()).isEqualTo(1080L);
        assertThat(orderA.lines()).hasSize(2);
        assertThat(orderA.lines()).allSatisfy(line -> assertThat(line.id()).isPositive());
        assertThat(orderA.lines()).extracting(line -> line.skuId()).containsExactly(skuA1, skuA2);
        assertThat(orderA.shipment().consignee().name()).isEqualTo("赫星");
        assertThat(orderA.shipment().consignee().postalCode()).isEqualTo("100020");

        ShopOrder orderB = created.get(1);
        assertThat(orderB.id()).isGreaterThan(orderA.id());
        assertThat(orderB.merchantId()).isEqualTo(MERCHANT_B);
        assertThat(orderB.totalPoints()).isEqualTo(500L);
        assertThat(orderB.lines()).singleElement().satisfies(line -> {
            assertThat(line.id()).isPositive();
            assertThat(line.skuId()).isEqualTo(skuB1);
        });
        assertThat(orderB.shipment().consignee().name()).isEqualTo("赫星");

        List<ShopOrder> replayed = batchedService.checkout(BUYER, items, null, addressId, "key-batch-save-all", null);
        assertThat(replayed).extracting(ShopOrder::id).containsExactly(orderA.id(), orderB.id());
        assertThat(replayed.get(0).lines()).extracting(line -> line.id())
                .containsExactlyElementsOf(orderA.lines().stream().map(line -> line.id()).toList());
        assertThat(replayed.get(1).lines()).extracting(line -> line.id())
                .containsExactlyElementsOf(orderB.lines().stream().map(line -> line.id()).toList());
    }

    // ------------------------------------------------------------------
    // 积分支付策略（mall_policy.allowPointsPayment）
    // ------------------------------------------------------------------

    @Test
    void quoteSuppressesPointsPayabilityTotalsAndShippingWhenPointsPaymentIsDisabled() {
        when(settings.allowPointsPayment()).thenReturn(false);
        shippingPolicies.save(MERCHANT_A, new ShippingPolicy(new BigDecimal("10.00"), 100L, new BigDecimal("99.00"), 1000L));
        shippingPolicies.save(MERCHANT_B, new ShippingPolicy(new BigDecimal("12.00"), 120L, null, 800L));
        long dualSku = listedSku(MERCHANT_A, "双价立牌", "39.90", 500L, 100);
        long pointsOnlySku = listedSku(MERCHANT_B, "纯积分徽章", null, 300L, 100);

        List<CheckoutService.OrderQuote> quotes = service.quote(BUYER,
                List.of(new CheckoutService.Item(dualSku, 1), new CheckoutService.Item(pointsOnlySku, 1)), null);

        assertThat(quotes).hasSize(2);
        CheckoutService.OrderQuote dualQuote = quotes.get(0);
        assertThat(dualQuote.cashPayable()).isTrue();
        assertThat(dualQuote.pointsPayable()).isFalse();
        assertThat(dualQuote.goodsPoints()).isZero();
        assertThat(dualQuote.shippingPoints()).isZero();
        assertThat(dualQuote.totalPoints()).isZero();
        assertThat(dualQuote.freeShippingOverPoints()).isNull();
        assertThat(dualQuote.totalAmount()).isEqualByComparingTo("49.90");

        CheckoutService.OrderQuote pointsOnlyQuote = quotes.get(1);
        assertThat(pointsOnlyQuote.cashPayable()).isFalse();
        assertThat(pointsOnlyQuote.pointsPayable()).isFalse();
        assertThat(pointsOnlyQuote.goodsPoints()).isZero();
        assertThat(pointsOnlyQuote.shippingPoints()).isZero();
        assertThat(pointsOnlyQuote.totalPoints()).isZero();
        assertThat(pointsOnlyQuote.freeShippingOverPoints()).isNull();
    }

    @Test
    void checkoutRejectsPointsOnlyGroupWith403WithoutDeductingStockOrDeletingCartWhenPointsPaymentDisabled() {
        when(settings.allowPointsPayment()).thenReturn(false);
        long cashSku = listedSku(MERCHANT_A, "现金商品", "29.90", null, 10);
        long pointsOnlySku = listedSku(MERCHANT_B, "积分限定", null, 500L, 10);
        CartItem cartA = carts.save(CartItem.create(BUYER, cashSku, 1));
        CartItem cartB = carts.save(CartItem.create(BUYER, pointsOnlySku, 1));

        assertThatThrownBy(() -> service.checkout(BUYER, null, List.of(cartA.id(), cartB.id()),
                null, "key-points-disabled", null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException business = (BusinessException) ex;
                    assertThat(business.getStatus()).isEqualTo(403);
                    assertThat(business.getMessageKey()).isEqualTo("commerce.order.points_payment_disabled");
                });

        assertThat(stock.stockOf(cashSku)).isEqualTo(10);
        assertThat(stock.stockOf(pointsOnlySku)).isEqualTo(10);
        assertThat(orders.findByBuyer(BUYER, null, null, new PageWindow(0, 20)).content()).isEmpty();
        assertThat(carts.findByUserAndIds(BUYER, List.of(cartA.id(), cartB.id()))).hasSize(2);
    }

    @Test
    void checkoutAllowsDualPricedItemUsingQuoteTotalsWhenPointsPaymentDisabled() {
        when(settings.allowPointsPayment()).thenReturn(false);
        long dualSku = listedSku(MERCHANT_A, "双价挂件", "45.00", 500L, 20);
        List<CheckoutService.OrderQuote> quotes = service.quote(BUYER,
                List.of(new CheckoutService.Item(dualSku, 1)), null);
        List<CheckoutService.ConfirmedTotal> confirmed = quotes.stream()
                .map(q -> new CheckoutService.ConfirmedTotal(q.merchantId(), q.totalAmount(), q.totalPoints()))
                .toList();

        List<ShopOrder> created = service.checkout(BUYER,
                List.of(new CheckoutService.Item(dualSku, 1)), null, null, "key-dual-cash", confirmed);

        assertThat(created).singleElement().satisfies(order -> {
            assertThat(order.totalAmount()).isEqualByComparingTo("45.00");
            assertThat(order.shippingPoints()).isZero();
        });
    }

    // ------------------------------------------------------------------
    // 按商户买家备注
    // ------------------------------------------------------------------

    @Test
    void checkoutPersistsNormalizedPerMerchantBuyerNotesAndIgnoresUnknownMerchants() {
        long skuA = listedSku(MERCHANT_A, "立牌", "39.90", null, 50);
        long skuB = listedSku(MERCHANT_B, "徽章", "19.90", null, 50);
        java.util.Map<Long, String> notes = java.util.Map.of(
                MERCHANT_A, "  请加厚泡沫包装  ",
                MERCHANT_B, "   ",
                9999L, "未知商户备注");

        List<ShopOrder> created = service.checkout(BUYER,
                List.of(new CheckoutService.Item(skuA, 1), new CheckoutService.Item(skuB, 1)),
                null, null, "key-notes-1", null, notes);

        assertThat(created).hasSize(2);
        assertThat(created.get(0).merchantId()).isEqualTo(MERCHANT_A);
        assertThat(created.get(0).buyerNote()).isEqualTo("请加厚泡沫包装");
        assertThat(created.get(1).merchantId()).isEqualTo(MERCHANT_B);
        assertThat(created.get(1).buyerNote()).isNull();
    }

    @Test
    void checkoutRejectsBuyerNoteLongerThan300CharactersAndTooManyNoteEntries() {
        long skuA = listedSku(MERCHANT_A, "立牌", "39.90", null, 50);
        String tooLong = "a".repeat(ShopOrder.BUYER_NOTE_MAX_LENGTH + 1);

        assertThatThrownBy(() -> service.checkout(BUYER, List.of(new CheckoutService.Item(skuA, 1)),
                null, null, "key-note-long", null, java.util.Map.of(MERCHANT_A, tooLong)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException business = (BusinessException) ex;
                    assertThat(business.getStatus()).isEqualTo(400);
                    assertThat(business.getMessageKey()).isEqualTo("commerce.order.buyer_note_too_long");
                });

        java.util.Map<Long, String> tooMany = new java.util.LinkedHashMap<>();
        for (long i = 1; i <= CheckoutService.MAX_LINES_PER_CHECKOUT + 1; i++) {
            tooMany.put(i, "note-" + i);
        }
        assertThatThrownBy(() -> service.checkout(BUYER, List.of(new CheckoutService.Item(skuA, 1)),
                null, null, "key-note-many", null, tooMany))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException business = (BusinessException) ex;
                    assertThat(business.getStatus()).isEqualTo(400);
                    assertThat(business.getMessageKey()).isEqualTo("commerce.order.too_many_buyer_notes");
                });
    }

    @Test
    void checkoutIdempotencyIncludesNormalizedBuyerNotesInFingerprint() {
        long skuA = listedSku(MERCHANT_A, "立牌", "39.90", null, 50);
        List<CheckoutService.Item> items = List.of(new CheckoutService.Item(skuA, 1));

        List<ShopOrder> first = service.checkout(BUYER, items, null, null, "key-note-idem", null,
                java.util.Map.of(MERCHANT_A, "  周末配送  "));
        List<ShopOrder> replay = service.checkout(BUYER, items, null, null, "key-note-idem", null,
                java.util.Map.of(MERCHANT_A, "周末配送"));
        assertThat(replay).extracting(ShopOrder::id).containsExactlyElementsOf(first.stream().map(ShopOrder::id).toList());

        assertThatThrownBy(() -> service.checkout(BUYER, items, null, null, "key-note-idem", null,
                java.util.Map.of(MERCHANT_A, "工作日配送")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException business = (BusinessException) ex;
                    assertThat(business.getStatus()).isEqualTo(409);
                    assertThat(business.getMessageKey()).isEqualTo("commerce.order.idempotency_conflict");
                });
    }
}
