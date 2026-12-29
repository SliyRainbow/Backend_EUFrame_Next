package com.eypasoft.euframe.commerce.product.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.application.port.in.ProductSkuView;
import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.product.application.StorefrontProductCardView;
import com.eypasoft.euframe.commerce.product.application.StorefrontProductView;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 卡片上那几个派生值的口径。
 *
 * <p>重点是划线价：它和现价必须出自同一条规格。拿最便宜规格的现价配最贵规格的原价
 * 能凑出一个很好看、但谁也买不到的折扣——那是虚假标价，不是展示技巧。</p>
 *
 * <p>直接从契约视图构造而不是从领域聚合走一遍：这个 record 的职责就是
 * view → response，中间多垫一层聚合只会让失败时分不清是谁算错了。</p>
 */
class StorefrontProductResponseTest {

    private static final Instant NOW = Instant.parse("2026-09-23T08:00:00Z");

    private static ProductSkuView sku(long id, String name, String amount, String original, boolean active) {
        return new ProductSkuView(id, null, name, new BigDecimal(amount), null,
                original == null ? null : new BigDecimal(original),
                10, 0, active, null, new BigDecimal(amount), null);
    }

    private static StorefrontProductResponse responseOf(ProductSkuView... skus) {
        return responseOf(null, skus);
    }

    private static StorefrontProductResponse responseOf(ProductDiscount productDiscount, ProductSkuView... skus) {
        ProductView product = new ProductView(1L, 11L, null, "抱枕", null, null, null,
                "/api/v1/media/5698/content", ProductStatus.LISTED, null, null, null, NOW,
                List.of(skus), List.of(), List.of());
        return StorefrontProductResponse.of(new StorefrontProductView(product,
                new MerchantSummary(11L, "夜流的小铺", "https://cdn.example.com/shop.png", true), productDiscount));
    }

    @Test
    void theSellersNameAndAvatarRideAlongInBothTheListAndTheDetailShape() {
        StorefrontProductResponse detail = responseOf(sku(1L, "默认", "20.00", null, true));

        assertThat(detail.merchantName()).isEqualTo("夜流的小铺");
        assertThat(detail.merchantAvatarUrl()).isEqualTo("https://cdn.example.com/shop.png");
        // 列表卡片也画店铺头像：瘦身时不能把它一起裁掉
        assertThat(detail.withoutSkus().merchantAvatarUrl()).isEqualTo("https://cdn.example.com/shop.png");
    }

    @Test
    void pointsOriginalPriceMatchesTheLowestPointsSkuAndSurvivesListProjection() {
        var sale = new ProductDiscount(1L, "消费立减", new BigDecimal("0.50"), NOW, null);
        var cheapest = new ProductSkuView(1L, null, "默认", null, 499L, null, 10, 0, true, null, null, 998L);
        var other = new ProductSkuView(2L, null, "大号", null, 1500L, null, 10, 1, true, null, null, 3000L);
        var detail = responseOf(sale, cheapest, other);
        assertThat(detail.originalPoints()).isEqualTo(998L);
        assertThat(detail.withoutSkus().originalPoints()).isEqualTo(998L);
        assertThat(responseOf(cheapest, other).originalPoints()).isNull();
    }

    @Test
    void aRunningProductDiscountRidesAlongInBothShapesSoTheCardCanShowABadge() {
        ProductDiscount sale = new ProductDiscount(1L, null, new BigDecimal("0.85"), NOW, NOW.plusSeconds(3600));
        StorefrontProductResponse detail = responseOf(sale, sku(1L, "默认", "17.00", "20.00", true));

        assertThat(detail.productDiscount().rate()).isEqualByComparingTo("0.85");
        assertThat(detail.productDiscount().endsAt()).isEqualTo(NOW.plusSeconds(3600));
        assertThat(detail.withoutSkus().productDiscount()).isEqualTo(detail.productDiscount());
        assertThat(responseOf(sku(1L, "默认", "20.00", null, true)).productDiscount()).isNull();
    }

    @Test
    void strikethroughPriceComesFromTheSameSkuAsTheDisplayedPrice() {
        StorefrontProductResponse response = responseOf(
                sku(1L, "小号", "20.00", "30.00", true),
                sku(2L, "大号", "50.00", "99.00", true));

        // 现价取最便宜那条（20），划线价就必须是那条的 30，而不是别条的 99
        assertThat(response.minPriceAmount()).isEqualByComparingTo("20.00");
        assertThat(response.originalAmount()).isEqualByComparingTo("30.00");
    }

    @Test
    void noStrikethroughWhenTheOriginalPriceIsNotActuallyHigher() {
        assertThat(responseOf(sku(1L, "默认", "20.00", "20.00", true)).originalAmount()).isNull();
        assertThat(responseOf(sku(1L, "默认", "20.00", "15.00", true)).originalAmount()).isNull();
        assertThat(responseOf(sku(1L, "默认", "20.00", null, true)).originalAmount()).isNull();
    }

    @Test
    void countsOnlySellableSkusSoDisabledOnesDoNotInflateTheCard() {
        StorefrontProductResponse response = responseOf(
                sku(1L, "小号", "20.00", null, true),
                sku(2L, "中号", "30.00", null, true),
                sku(3L, "大号", "50.00", null, false));

        assertThat(response.skuCount()).isEqualTo(2);
    }

    @Test
    void theDisabledCheapestSkuDoesNotSetThePrice() {
        StorefrontProductResponse response = responseOf(
                sku(1L, "清仓（已停用）", "1.00", "99.00", false),
                sku(2L, "正常款", "20.00", "30.00", true));

        // 停用规格对买家不存在，不能拿它的 1 元当起售价，更不能拿它的 99 当划线价
        assertThat(response.minPriceAmount()).isEqualByComparingTo("20.00");
        assertThat(response.originalAmount()).isEqualByComparingTo("30.00");
    }

    @Test
    void listVariantKeepsTheCardFieldsButDropsTheDetailPayload() {
        StorefrontProductResponse detail = responseOf(sku(1L, "默认", "20.00", "30.00", true));
        StorefrontProductResponse response = detail.withoutSkus();

        assertThat(detail.videoUrl()).isEqualTo("/api/v1/media/5698/content");
        // 卡片要画的派生值必须活过 withoutSkus——否则列表页永远没有划线价和规格数
        assertThat(response.minPriceAmount()).isEqualByComparingTo("20.00");
        assertThat(response.originalAmount()).isEqualByComparingTo("30.00");
        assertThat(response.skuCount()).isEqualTo(1);
        assertThat(response.videoUrl()).isNull();
        assertThat(response.skus()).isEmpty();
        assertThat(response.imageUrls()).isEmpty();
        assertThat(response.attributes()).isEmpty();
    }

    @Test
    void picksTheDeepestMarkdownAmongSkusThatShareTheStartingPrice() {
        StorefrontProductResponse response = responseOf(
                sku(1L, "紫悦款", "39.00", null, true),
                sku(2L, "云宝黛西款", "39.00", "49.00", true),
                sku(3L, "塞拉斯蒂娅款", "39.00", "45.00", true));

        // 三款同价，其中确实存在一条 39 元买到、原价 49 的规格——与 minPriceAmount
        // 的"起"同一口径。若按列表顺序取第一条，角标就取决于商户怎么排规格了。
        assertThat(response.originalAmount()).isEqualByComparingTo("49.00");
    }

    @Test
    void ignoresMarkdownsThatOnlyExistOnPricierSkus() {
        StorefrontProductResponse response = responseOf(
                sku(1L, "小号", "20.00", null, true),
                sku(2L, "大号", "50.00", "99.00", true));

        // 卡片写的是"¥20 起"，拿大号的 99 来划线就是谁也买不到的折扣
        assertThat(response.minPriceAmount()).isEqualByComparingTo("20.00");
        assertThat(response.originalAmount()).isNull();
    }

    @Test
    void survivesAPointsOnlySkuSittingBesideACashOne() {
        StorefrontProductResponse response = responseOf(
                new ProductSkuView(1L, null, "积分兑换", null, 500L, null, 10, 0, true, null, null, 500L),
                sku(2L, "现金款", "20.00", "30.00", true));

        assertThat(response.originalAmount()).isEqualByComparingTo("30.00");
        assertThat(response.minPricePoints()).isEqualTo(500L);
    }

    // ------------------------------------------------------------------
    // 轻量卡片投影直出响应（StorefrontProductCardView）
    // ------------------------------------------------------------------

    private static StorefrontProductResponse cardResponseOf(
            MerchantSummary seller,
            ProductDiscount discount,
            ProductPersistencePort.ActiveSkuPricing... activeSkus) {
        var card = new ProductPersistencePort.ProductCard(
                1L, 11L, 2L, "抱枕", "副标题", "https://cdn.example.com/cover.png", NOW, List.of(activeSkus));
        return StorefrontProductResponse.of(new StorefrontProductCardView(card, seller, discount));
    }

    @Test
    void cardFactoryBreaksDiscountRoundingTiesByHighestOriginalForBothCashAndPoints() {
        // 10.01 * 0.50 = 5.005 -> 5.01；10.02 * 0.50 = 5.010 -> 5.01，两者折后同价，原价应取更高的 10.02
        // 101 * 0.50 = 50.5 -> 51；102 * 0.50 = 51.0 -> 51，两者折后同积分，原积分应取更高的 102
        var sale = new ProductDiscount(1L, "半价", new BigDecimal("0.50"), NOW, NOW.plusSeconds(3600));
        var seller = new MerchantSummary(11L, "夜流的小铺", "https://cdn.example.com/shop.png", true);
        var response = cardResponseOf(seller, sale,
                new ProductPersistencePort.ActiveSkuPricing(new BigDecimal("10.01"), 101L, null, 5),
                new ProductPersistencePort.ActiveSkuPricing(new BigDecimal("10.02"), 102L, null, 5),
                new ProductPersistencePort.ActiveSkuPricing(new BigDecimal("20.00"), 300L, new BigDecimal("50.00"), 5));

        assertThat(response.minPriceAmount()).isEqualByComparingTo("5.01");
        assertThat(response.originalAmount()).isEqualByComparingTo("10.02");
        assertThat(response.minPricePoints()).isEqualTo(51L);
        assertThat(response.originalPoints()).isEqualTo(102L);
        assertThat(response.skuCount()).isEqualTo(3);
        assertThat(response.soldOut()).isFalse();
        assertThat(response.description()).isNull();
        assertThat(response.videoUrl()).isNull();
        assertThat(response.skus()).isEmpty();
        assertThat(response.imageUrls()).isEmpty();
        assertThat(response.attributes()).isEmpty();
        assertThat(response.productDiscount().name()).isEqualTo("半价");
    }

    @Test
    void cardFactoryHandlesPurePointsSkusWithAndWithoutDiscount() {
        var seller = new MerchantSummary(11L, "夜流的小铺", null, true);
        var pointsSku = new ProductPersistencePort.ActiveSkuPricing(null, 998L, null, 10);

        var regular = cardResponseOf(seller, null, pointsSku);
        assertThat(regular.minPriceAmount()).isNull();
        assertThat(regular.originalAmount()).isNull();
        assertThat(regular.minPricePoints()).isEqualTo(998L);
        assertThat(regular.originalPoints()).isNull();

        var sale = new ProductDiscount(1L, "积分特惠", new BigDecimal("0.50"), NOW, null);
        var discounted = cardResponseOf(seller, sale, pointsSku);
        assertThat(discounted.minPriceAmount()).isNull();
        assertThat(discounted.minPricePoints()).isEqualTo(499L);
        assertThat(discounted.originalPoints()).isEqualTo(998L);
    }

    @Test
    void cardFactoryHandlesZeroActiveSkusAndStockRulesAndMissingMerchant() {
        var noSkus = cardResponseOf(null, null);
        assertThat(noSkus.skuCount()).isZero();
        assertThat(noSkus.soldOut()).isTrue();
        assertThat(noSkus.minPriceAmount()).isNull();
        assertThat(noSkus.minPricePoints()).isNull();
        assertThat(noSkus.originalAmount()).isNull();
        assertThat(noSkus.originalPoints()).isNull();
        assertThat(noSkus.merchantName()).isNull();
        assertThat(noSkus.merchantAvatarUrl()).isNull();

        var unlimitedStock = cardResponseOf(null, null,
                new ProductPersistencePort.ActiveSkuPricing(new BigDecimal("19.90"), null, null, null));
        assertThat(unlimitedStock.skuCount()).isEqualTo(1);
        assertThat(unlimitedStock.soldOut()).isFalse();

        var outOfStock = cardResponseOf(null, null,
                new ProductPersistencePort.ActiveSkuPricing(new BigDecimal("19.90"), null, null, 0));
        assertThat(outOfStock.skuCount()).isEqualTo(1);
        assertThat(outOfStock.soldOut()).isTrue();
    }
}
