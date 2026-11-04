package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductTest {

    private static final long MERCHANT = 11L;
    private static final long ADMIN = 3L;
    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");

    private static ProductListing listing() {
        return new ProductListing("亚克力立牌", "限定款", "12cm 高", null, null);
    }

    private static ProductSku sku(long id) {
        return ProductSku.rehydrate(id, null, "标准款",
                new SkuPricing(new BigDecimal("39.90"), null, null), 100, 0, true, null);
    }

    /** 处于指定状态、带一条在售规格的实物商品。 */
    private static Product physical(ProductStatus status) {
        return Product.rehydrate(1L, MERCHANT, listing(), ProductMedia.empty(),
                status, null, null, null, status.isPurchasable() ? NOW : null, List.of(sku(5L)));
    }

    // ------------------------------------------------------------------
    // 上架路径受开关控制
    // ------------------------------------------------------------------

    @Test
    void newProductStartsAsDraftWithNoReviewTrace() {
        Product product = Product.draft(MERCHANT, listing(), ProductMedia.empty());

        assertThat(product.status()).isEqualTo(ProductStatus.DRAFT);
        assertThat(product.id()).isEqualTo(Product.UNSAVED_ID);
        assertThat(product.reviewerUserId()).isNull();
        assertThat(product.listedAt()).isNull();
        assertThat(product.skus()).isEmpty();
    }

    @Test
    void submittingGoesToReviewWhenTheToggleIsOn() {
        Product product = physical(ProductStatus.DRAFT);

        product.submitForListing(true, NOW);

        assertThat(product.status()).isEqualTo(ProductStatus.IN_REVIEW);
        // 尚未上架，不该有上架时间
        assertThat(product.listedAt()).isNull();
    }

    @Test
    void submittingListsImmediatelyWhenTheToggleIsOff() {
        Product product = physical(ProductStatus.DRAFT);

        product.submitForListing(false, NOW);

        assertThat(product.status()).isEqualTo(ProductStatus.LISTED);
        assertThat(product.listedAt()).isEqualTo(NOW);
        assertThat(product.isPurchasable()).isTrue();
    }

    @Test
    void resubmittingClearsThePreviousRejection() {
        Product product = Product.rehydrate(1L, MERCHANT, listing(), ProductMedia.empty(),
                ProductStatus.REJECTED, ADMIN, "图片不合规", NOW, null, List.of(sku(5L)));

        product.submitForListing(true, NOW);

        // 上一轮的驳回理由不该跟着新一轮申请继续展示
        assertThat(product.reviewNote()).isNull();
        assertThat(product.reviewerUserId()).isNull();
        assertThat(product.reviewedAt()).isNull();
    }

    // ------------------------------------------------------------------
    // 管理员处置权与审核开关无关（用户明确要求）
    // ------------------------------------------------------------------

    @Test
    void adminCanSuspendAListedProductRegardlessOfTheReviewToggle() {
        // 开关关闭时商品直接上架、从未进过审核队列；管理员仍然必须能下架它。
        Product product = physical(ProductStatus.DRAFT);
        product.submitForListing(false, NOW);

        product.suspend(ADMIN, "售假", NOW);

        assertThat(product.status()).isEqualTo(ProductStatus.SUSPENDED);
        assertThat(product.reviewerUserId()).isEqualTo(ADMIN);
        assertThat(product.reviewNote()).isEqualTo("售假");
        assertThat(product.isPurchasable()).isFalse();
    }

    @Test
    void adminCanSuspendFromAnyStateExceptAlreadySuspended() {
        for (ProductStatus status : List.of(ProductStatus.DRAFT, ProductStatus.IN_REVIEW,
                ProductStatus.LISTED, ProductStatus.REJECTED, ProductStatus.DELISTED)) {
            Product product = physical(status);
            assertThatCode(() -> product.suspend(ADMIN, "违规", NOW))
                    .as("admin must be able to suspend from %s", status)
                    .doesNotThrowAnyException();
        }

        Product already = physical(ProductStatus.SUSPENDED);
        assertThatThrownBy(() -> already.suspend(ADMIN, "违规", NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已被下架");
    }

    @Test
    void adminEditIsAuthoritativeAndDoesNotChangeStatus() {
        Product product = physical(ProductStatus.LISTED);

        product.editByAdmin(new ProductListing("亚克力立牌（已修正）", null, null, null, null));

        // 管理员改动不该把商品退回审核队列——那会把平台的权威操作降格成一次商户提交
        assertThat(product.status()).isEqualTo(ProductStatus.LISTED);
        assertThat(product.listing().title()).isEqualTo("亚克力立牌（已修正）");
    }

    @Test
    void platformDecisionsAlwaysRequireAReason() {
        Product listed = physical(ProductStatus.LISTED);
        assertThatThrownBy(() -> listed.suspend(ADMIN, "  ", NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("理由");

        Product inReview = physical(ProductStatus.IN_REVIEW);
        assertThatThrownBy(() -> inReview.reject(ADMIN, null, NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("理由");
    }

    // ------------------------------------------------------------------
    // 商户不能绕过平台处置
    // ------------------------------------------------------------------

    @Test
    void merchantCannotRelistOrEditASuspendedProduct() {
        Product product = physical(ProductStatus.SUSPENDED);

        assertThatThrownBy(() -> product.submitForListing(false, NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能由商户上架");
        assertThatThrownBy(() -> product.editByMerchant(listing(), ProductMedia.empty(), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能修改");
    }

    @Test
    void merchantCanRelistAfterSelfDelisting() {
        Product product = physical(ProductStatus.LISTED);

        product.delistByMerchant();
        assertThat(product.status()).isEqualTo(ProductStatus.DELISTED);

        // 自行下架是可逆的，这正是它与 SUSPENDED 分成两个状态的原因
        product.submitForListing(false, NOW);
        assertThat(product.status()).isEqualTo(ProductStatus.LISTED);
    }

    @Test
    void reinstatingReturnsToDraftRatherThanStraightBackToSale() {
        Product product = physical(ProductStatus.SUSPENDED);

        product.reinstate(ADMIN, "申诉通过", NOW);

        // 由商户重新提交、按当时的开关再走一次流程，比平台替他决定"现在可以卖了"稳妥
        assertThat(product.status()).isEqualTo(ProductStatus.DRAFT);
        assertThat(product.isPurchasable()).isFalse();
    }

    // ------------------------------------------------------------------
    // 改描述要重审，改价调库存不要
    // ------------------------------------------------------------------

    @Test
    void editingAListedProductReturnsItToReviewWhenTheToggleIsOn() {
        Product product = physical(ProductStatus.LISTED);

        product.editByMerchant(new ProductListing("换了个名字", null, null, null, null), ProductMedia.empty(), true);

        // 否则"先上架无害内容、过审后再改成别的"就是一条绕过审核的通路
        assertThat(product.status()).isEqualTo(ProductStatus.IN_REVIEW);
    }

    @Test
    void editingAListedProductKeepsItOnSaleWhenTheToggleIsOff() {
        Product product = physical(ProductStatus.LISTED);

        product.editByMerchant(new ProductListing("换了个名字", null, null, null, null), ProductMedia.empty(), false);

        assertThat(product.status()).isEqualTo(ProductStatus.LISTED);
    }

    @Test
    void repricingAndRestockingNeverTriggerReview() {
        Product product = physical(ProductStatus.LISTED);

        product.repriceSku(5L, new SkuPricing(new BigDecimal("29.90"), null, null));
        product.restockSku(5L, 50);

        // 每次补货都重审会让开关一打开商城就无法运营
        assertThat(product.status()).isEqualTo(ProductStatus.LISTED);
        assertThat(product.skus().getFirst().stockQuantity()).isEqualTo(50);
    }

    // ------------------------------------------------------------------
    // 规格相关的聚合不变量
    // ------------------------------------------------------------------

    @Test
    void listingRequiresAtLeastOneActiveSku() {
        Product empty = Product.rehydrate(1L, MERCHANT, listing(), ProductMedia.empty(),
                ProductStatus.DRAFT, null, null, null, null, List.of());

        assertThatThrownBy(() -> empty.submitForListing(false, NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("至少需要一条");
    }

    @Test
    void approvalAlsoRefusesAProductWithNothingToSell() {
        Product empty = Product.rehydrate(1L, MERCHANT, listing(), ProductMedia.empty(),
                ProductStatus.IN_REVIEW, null, null, null, null, List.of());

        assertThatThrownBy(() -> empty.approve(ADMIN, "ok", NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("至少需要一条");
    }

    @Test
    void aListedProductCannotBeEmptiedOfItsLastSellableSku() {
        Product product = physical(ProductStatus.LISTED);

        assertThatThrownBy(() -> product.changeSkuActive(5L, false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("至少要保留一条");
        assertThatThrownBy(() -> product.removeSku(5L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("至少要保留一条");
    }

    @Test
    void approvedProductGoesOnSaleWithATimestamp() {
        Product product = physical(ProductStatus.IN_REVIEW);

        product.approve(ADMIN, "通过", NOW);

        assertThat(product.status()).isEqualTo(ProductStatus.LISTED);
        assertThat(product.listedAt()).isEqualTo(NOW);
        assertThat(product.reviewerUserId()).isEqualTo(ADMIN);
    }

    // ------------------------------------------------------------------
    // 库存与价格上限（商户只卖实物）
    // ------------------------------------------------------------------

    @Test
    void aSkuMustCarryAStockQuantity() {
        Product product = Product.draft(MERCHANT, listing(), ProductMedia.empty());
        ProductSku unlimited = ProductSku.create(null, "标准款",
                new SkuPricing(new BigDecimal("1.00"), null, null), null, 0, null);

        // 仓里没有的东西不该能无限卖
        assertThatThrownBy(() -> product.addSku(unlimited))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请设置库存数量");
    }

    @Test
    void restockingToUnlimitedIsRejected() {
        Product product = physical(ProductStatus.LISTED);

        assertThatThrownBy(() -> product.restockSku(5L, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请设置库存数量");
    }

    @Test
    void addingOrRepricingAboveThePriceCapIsRejected() {
        Product product = physical(ProductStatus.LISTED);
        SkuPricing tooExpensive = new SkuPricing(SkuPricing.MAX_AMOUNT.add(new BigDecimal("0.01")), null, null);
        SkuPricing tooManyPoints = new SkuPricing(null, SkuPricing.MAX_POINTS + 1, null);

        assertThatThrownBy(() -> product.addSku(ProductSku.create(null, "天价款", tooExpensive, 1, 1, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("现金价不能超过");
        assertThatThrownBy(() -> product.repriceSku(5L, tooManyPoints))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("积分价不能超过");
        // 失败的改价不留痕迹
        assertThat(product.skus().getFirst().pricing().amount()).isEqualByComparingTo("39.90");
    }

    @Test
    void skuListIsNotWritableFromOutsideTheAggregate() {
        Product product = physical(ProductStatus.LISTED);

        // 规格的增删改必须经由聚合根的意图方法，否则那些不变量形同虚设
        assertThatThrownBy(() -> product.skus().add(sku(9L)))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    // ------------------------------------------------------------------
    // 规格图
    // ------------------------------------------------------------------

    @Test
    void skuImageIsOptionalAndNormalized() {
        Product product = Product.draft(MERCHANT, listing(), ProductMedia.empty());
        product.addSku(ProductSku.create(null, "标准款",
                new SkuPricing(new BigDecimal("39.90"), null, null), 100, 0,
                "  https://cdn.example.com/sku.png  "));

        ProductSku sku = product.skus().getFirst();
        // 空白归一：与 coverUrl 同一套
        assertThat(sku.imageUrl()).isEqualTo("https://cdn.example.com/sku.png");

        // 清空：空串归一成 null——「有图但全是空格」和「没有图」不该是两种状态
        product.describeSku(sku.id(), null, "标准款", "  ", 0);
        assertThat(sku.imageUrl()).isNull();
    }

    @Test
    void anOverlongSkuImageIsRejected() {
        Product product = Product.draft(MERCHANT, listing(), ProductMedia.empty());

        // 在这里报可读的业务错误，而不是让超长值一路走到数据库抛截断异常
        assertThatThrownBy(() -> product.addSku(ProductSku.create(null, "标准款",
                new SkuPricing(new BigDecimal("39.90"), null, null), 100, 0,
                "x".repeat(501))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("规格图地址过长");
    }
}
