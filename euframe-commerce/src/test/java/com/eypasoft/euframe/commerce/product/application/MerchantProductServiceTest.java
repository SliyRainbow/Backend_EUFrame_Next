package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.application.port.in.ProductSkuView;
import com.eypasoft.euframe.commerce.application.port.in.ProductView;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.product.domain.ProductCategory;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MerchantProductServiceTest {

    private static final long MERCHANT = 11L;
    private static final long OWNER = 21L;
    private static final long OUTSIDER = 99L;
    private static final long RIVAL_MERCHANT = 12L;
    private static final long RIVAL = 98L;
    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");

    private InMemoryProducts products;
    private InMemoryProductCategories categories;
    private RuntimeSettingsProvider settings;
    private MerchantProductService service;

    @BeforeEach
    void setUp() {
        products = new InMemoryProducts();
        categories = new InMemoryProductCategories();
        settings = mock(RuntimeSettingsProvider.class);
        service = serviceFor(new MerchantStorageStub(MERCHANT, OWNER).withShop(RIVAL_MERCHANT, RIVAL));
    }

    private MerchantProductService serviceFor(MerchantStorageStub merchants) {
        return new MerchantProductService(products, merchants.workspace(), categories, settings,
                new ProductDescriptionService(new com.eypasoft.euframe.commerce.product.adapter.out.sanitization.JsoupProductDescriptionSanitizer(),
                mock(com.eypasoft.euframe.commerce.product.application.port.out.ProductImageAccessPort.class),
                mock(com.eypasoft.euframe.commerce.product.application.port.out.ProductDescriptionImages.class)),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private ProductView draftWithSku() {
        ProductView draft = service.createDraft(OWNER,
                new ProductListing("亚克力立牌", null, null, null, null), ProductMedia.empty());
        return service.saveSku(draft.id(), OWNER, new MerchantProductService.SkuCommand(
                null, "AC-001", "标准款", new BigDecimal("39.90"), null, null, 100, 0, null));
    }

    // ------------------------------------------------------------------
    // 上架路径由开关决定
    // ------------------------------------------------------------------

    @Test
    void submittingEntersTheReviewQueueWhenTheToggleIsOn() {
        when(settings.requireProductReview()).thenReturn(true);
        ProductView ready = draftWithSku();

        ProductView submitted = service.submitForListing(ready.id(), OWNER);

        assertThat(submitted.status()).isEqualTo(ProductStatus.IN_REVIEW);
        assertThat(submitted.listedAt()).isNull();
    }

    @Test
    void submittingGoesStraightOnSaleWhenTheToggleIsOff() {
        when(settings.requireProductReview()).thenReturn(false);
        ProductView ready = draftWithSku();

        ProductView submitted = service.submitForListing(ready.id(), OWNER);

        assertThat(submitted.status()).isEqualTo(ProductStatus.LISTED);
        assertThat(submitted.listedAt()).isEqualTo(NOW);
    }

    @Test
    void editingAListedProductReturnsItToReviewOnlyWhenTheToggleIsOn() {
        when(settings.requireProductReview()).thenReturn(false);
        ProductView listed = service.submitForListing(draftWithSku().id(), OWNER);

        // 关：改了还在售
        ProductView stillListed = service.editListing(listed.id(), OWNER,
                new ProductListing("新名字", null, null, null, null), ProductMedia.empty());
        assertThat(stillListed.status()).isEqualTo(ProductStatus.LISTED);

        // 开：改了退回审核，堵住"先上架无害内容、过审后再改成别的"这条路
        when(settings.requireProductReview()).thenReturn(true);
        ProductView backToReview = service.editListing(listed.id(), OWNER,
                new ProductListing("又换了个名字", null, null, null, null), ProductMedia.empty());
        assertThat(backToReview.status()).isEqualTo(ProductStatus.IN_REVIEW);
    }

    @Test
    void repricingAListedProductDoesNotDisturbItsStatus() {
        when(settings.requireProductReview()).thenReturn(true);
        ProductView ready = draftWithSku();
        when(settings.requireProductReview()).thenReturn(false);
        ProductView listed = service.submitForListing(ready.id(), OWNER);
        long skuId = listed.skus().getFirst().id();

        when(settings.requireProductReview()).thenReturn(true);
        ProductView repriced = service.saveSku(listed.id(), OWNER, new MerchantProductService.SkuCommand(
                skuId, "AC-001", "标准款", new BigDecimal("29.90"), null, null, 80, 0, null));

        // 每次补货/调价都重审会让开关一打开商城就没法运营
        assertThat(repriced.status()).isEqualTo(ProductStatus.LISTED);
        assertThat(repriced.skus().getFirst().priceAmount()).isEqualByComparingTo("29.90");
        assertThat(repriced.skus().getFirst().stockQuantity()).isEqualTo(80);
    }

    // ------------------------------------------------------------------
    // 归属鉴权
    // ------------------------------------------------------------------

    @Test
    void anotherMerchantsProductLooksLikeItDoesNotExist() {
        ProductView mine = draftWithSku();

        // 别家店的店主：返回 403 等于确认"这个 id 存在，只是不属于你"，那是一条可用来枚举他人商品的通道
        assertThatThrownBy(() -> service.getMine(mine.id(), RIVAL))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("商品不存在");
        assertThatThrownBy(() -> service.delist(mine.id(), RIVAL))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("商品不存在");
        assertThatThrownBy(() -> service.saveSku(mine.id(), RIVAL, new MerchantProductService.SkuCommand(
                null, null, "偷加的规格", new BigDecimal("0.01"), null, null, 1, 0, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("商品不存在");
    }

    @Test
    void auserWithoutAShopCannotCreateProducts() {
        assertThatThrownBy(() -> service.createDraft(OUTSIDER,
                new ProductListing("蹭一个", null, null, null, null), ProductMedia.empty()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("还没有开店");
    }

    @Test
    void aSuspendedShopCanSeeItsProductsButNotChangeThem() {
        ProductView mine = draftWithSku();
        MerchantProductService suspended = serviceFor(new MerchantStorageStub(MERCHANT, OWNER, MerchantStatus.SUSPENDED));

        // 被平台停用的店仍能进后台看自己的商品，但不能再改、再上架
        assertThat(suspended.getMine(mine.id(), OWNER).id()).isEqualTo(mine.id());
        assertThatThrownBy(() -> suspended.submitForListing(mine.id(), OWNER))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不可经营");
        assertThatThrownBy(() -> suspended.createDraft(OWNER,
                new ProductListing("新品", null, null, null, null), ProductMedia.empty()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不可经营");
    }

    @Test
    void merchantIdComesFromTheCallerNotFromTheRequest() {
        ProductView created = service.createDraft(OWNER,
                new ProductListing("亚克力立牌", null, null, null, null), ProductMedia.empty());

        // 商品归属由调用者的商户身份决定，接口上根本没有 merchantId 入参
        assertThat(created.merchantId()).isEqualTo(MERCHANT);
    }

    // ------------------------------------------------------------------
    // 分类必须存在且启用中
    // ------------------------------------------------------------------

    @Test
    void aDraftCannotPointAtAMissingOrInactiveCategory() {
        categories.seed(ProductCategory.rehydrate(1L, null, "retired", "已停用", null, 0, false));

        // 不拦的话，填错的 categoryId 要到落库时才撞外键，商户看到的就是一个 500
        assertThatThrownBy(() -> service.createDraft(OWNER,
                new ProductListing("亚克力立牌", null, null, null, 999L), ProductMedia.empty()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("分类不存在或已停用");
        assertThatThrownBy(() -> service.createDraft(OWNER,
                new ProductListing("亚克力立牌", null, null, null, 1L), ProductMedia.empty()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("分类不存在或已停用");
    }

    @Test
    void editingAListingAlsoRevalidatesTheCategory() {
        ProductCategory active = categories.seed(
                ProductCategory.rehydrate(1L, null, "physical", "实物商品", null, 0, true));
        ProductView draft = service.createDraft(OWNER,
                new ProductListing("亚克力立牌", null, null, null, active.id()), ProductMedia.empty());
        assertThat(draft.categoryId()).isEqualTo(active.id());

        assertThatThrownBy(() -> service.editListing(draft.id(), OWNER,
                new ProductListing("亚克力立牌", null, null, null, 999L), ProductMedia.empty()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("分类不存在或已停用");
    }

    // ------------------------------------------------------------------
    // 规格编辑
    // ------------------------------------------------------------------

    @Test
    void savingASkuWithoutAnIdAddsANewOneAndWithAnIdUpdatesInPlace() {
        ProductView withOne = draftWithSku();
        assertThat(withOne.skus()).hasSize(1);

        ProductView withTwo = service.saveSku(withOne.id(), OWNER, new MerchantProductService.SkuCommand(
                null, "AC-002", "豪华款", new BigDecimal("59.90"), null, null, 20, 1, null));
        assertThat(withTwo.skus()).hasSize(2);

        long firstSkuId = withTwo.skus().getFirst().id();
        ProductView renamed = service.saveSku(withOne.id(), OWNER, new MerchantProductService.SkuCommand(
                firstSkuId, "AC-001", "标准款（改名）", new BigDecimal("39.90"), null, null, 100, 0, null));

        assertThat(renamed.skus()).hasSize(2);
        assertThat(renamed.skus().getFirst().displayName()).isEqualTo("标准款（改名）");
    }

    @Test
    void savingASkuKeepsItsImage() {
        ProductView withImage = service.saveSku(draftWithSku().id(), OWNER,
                new MerchantProductService.SkuCommand(
                        null, "AC-002", "豪华款", new BigDecimal("59.90"), null, null, 20, 1,
                        "https://cdn.example.com/sku2.png"));

        // 规格图是买家选规格时要看的展示数据，保存后必须跟着视图回来
        assertThat(withImage.skus().get(1).imageUrl()).isEqualTo("https://cdn.example.com/sku2.png");
    }

    @Test
    void aProductCanBePricedInPointsAlone() {
        ProductView draft = service.createDraft(OWNER,
                new ProductListing("星河徽章", null, null, null, null), ProductMedia.empty());

        ProductView withSku = service.saveSku(draft.id(), OWNER, new MerchantProductService.SkuCommand(
                null, null, "单枚", null, 500L, null, 10, 0, null));

        ProductSkuView sku = withSku.skus().getFirst();
        assertThat(sku.acceptsPoints()).isTrue();
        assertThat(sku.acceptsMoney()).isFalse();
        assertThat(sku.stockQuantity()).isEqualTo(10);
    }

    @Test
    void aSkuWithoutAStockQuantityIsRejected() {
        ProductView draft = service.createDraft(OWNER,
                new ProductListing("星河徽章", null, null, null, null), ProductMedia.empty());

        // 商户卖的都是实物，仓里没有的东西不该能无限卖
        assertThatThrownBy(() -> service.saveSku(draft.id(), OWNER, new MerchantProductService.SkuCommand(
                null, null, "单枚", new BigDecimal("9.90"), null, null, null, 0, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请设置库存数量");
    }

    @Test
    void aFreeOrOverpricedSkuIsRejected() {
        ProductView draft = service.createDraft(OWNER,
                new ProductListing("星河徽章", null, null, null, null), ProductMedia.empty());

        assertThatThrownBy(() -> service.saveSku(draft.id(), OWNER, new MerchantProductService.SkuCommand(
                null, null, "赠品", BigDecimal.ZERO, null, null, 1, 0, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("现金价必须大于 0");
        assertThatThrownBy(() -> service.saveSku(draft.id(), OWNER, new MerchantProductService.SkuCommand(
                null, null, "天价", new BigDecimal("100000.01"), null, null, 1, 0, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("现金价不能超过");
    }

    @Test
    void myProductListIsScopedToMyShop() {
        when(settings.requireProductReview()).thenReturn(false);
        draftWithSku();

        assertThat(service.listMine(OWNER, null, new PageWindow(0, 20)).content()).hasSize(1);
        assertThatThrownBy(() -> service.listMine(OUTSIDER, null, new PageWindow(0, 20)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void createWorkspaceCreatesSkusSyncsCoverAndListsInOneStep() {
        when(settings.requireProductReview()).thenReturn(false);

        ProductView listed = service.createWorkspace(
                OWNER,
                new ProductListing("金属徽章", "限定周边", null, null, null),
                new ProductMedia(java.util.List.of("https://cdn.example.com/main.png", "https://cdn.example.com/sub.png"), java.util.List.of()),
                java.util.List.of(
                        new MerchantProductService.WorkspaceSkuCommand(
                                null, "BG-01", "鎏金款", new BigDecimal("29.90"), 300L, new BigDecimal("39.90"),
                                50, "https://cdn.example.com/sku-gold.png", true),
                        new MerchantProductService.WorkspaceSkuCommand(
                                null, "BG-02", "流银款", new BigDecimal("29.90"), 300L, null,
                                30, null, true)),
                true);

        assertThat(listed.status()).isEqualTo(ProductStatus.LISTED);
        assertThat(listed.coverUrl()).isEqualTo("https://cdn.example.com/main.png");
        assertThat(listed.skus()).hasSize(2);
        assertThat(listed.skus().get(0).displayName()).isEqualTo("鎏金款");
        assertThat(listed.skus().get(1).displayName()).isEqualTo("流银款");
    }

    @Test
    void updateWorkspaceKeepsListedStatusWhenOnlySkuPricingOrStockChanges() {
        when(settings.requireProductReview()).thenReturn(false);
        ProductView listed = service.createWorkspace(
                OWNER,
                new ProductListing("角色挂件", null, null, "https://cdn.example.com/cover.png", null),
                new ProductMedia(java.util.List.of("https://cdn.example.com/cover.png"), java.util.List.of()),
                java.util.List.of(new MerchantProductService.WorkspaceSkuCommand(
                        null, "PD-01", "默认规格", new BigDecimal("19.90"), null, null, 10, null, true)),
                true);
        long skuId = listed.skus().getFirst().id();

        when(settings.requireProductReview()).thenReturn(true);
        ProductView restocked = service.updateWorkspace(
                listed.id(),
                OWNER,
                new ProductListing("角色挂件", null, null, "https://cdn.example.com/cover.png", null),
                new ProductMedia(java.util.List.of("https://cdn.example.com/cover.png"), java.util.List.of()),
                java.util.List.of(new MerchantProductService.WorkspaceSkuCommand(
                        skuId, "PD-01", "默认规格", new BigDecimal("15.90"), null, null, 80, null, true)),
                false);
        assertThat(restocked.status()).isEqualTo(ProductStatus.LISTED);
        assertThat(restocked.skus().getFirst().priceAmount()).isEqualByComparingTo("15.90");
        assertThat(restocked.skus().getFirst().stockQuantity()).isEqualTo(80);

        ProductView retitled = service.updateWorkspace(
                listed.id(),
                OWNER,
                new ProductListing("角色挂件（新版）", null, null, "https://cdn.example.com/cover.png", null),
                new ProductMedia(java.util.List.of("https://cdn.example.com/cover.png"), java.util.List.of()),
                java.util.List.of(new MerchantProductService.WorkspaceSkuCommand(
                        skuId, "PD-01", "默认规格", new BigDecimal("15.90"), null, null, 80, null, true)),
                false);
        assertThat(retitled.status()).isEqualTo(ProductStatus.IN_REVIEW);
    }

    @Test
    void deleteMineEnforcesStatusOwnershipAndOpenTransactionGuard() {
        java.util.Set<Long> blockedProducts = new java.util.HashSet<>();
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, OWNER).withShop(RIVAL_MERCHANT, RIVAL);
        MerchantProductService guarded = new MerchantProductService(
                products,
                merchants.workspace(),
                categories,
                settings,
                new ProductDescriptionService(
                        new com.eypasoft.euframe.commerce.product.adapter.out.sanitization.JsoupProductDescriptionSanitizer(),
                        mock(com.eypasoft.euframe.commerce.product.application.port.out.ProductImageAccessPort.class),
                        mock(com.eypasoft.euframe.commerce.product.application.port.out.ProductDescriptionImages.class)),
                ProductMediaAssetService.noop(),
                blockedProducts::contains,
                Clock.fixed(NOW, ZoneOffset.UTC));

        when(settings.requireProductReview()).thenReturn(false);
        ProductView listed = guarded.submitForListing(draftWithSku().id(), OWNER);

        assertThatThrownBy(() -> guarded.deleteMine(listed.id(), OWNER))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getMessageKey()).isEqualTo("commerce.product.delete_listed_forbidden");
                });

        guarded.delist(listed.id(), OWNER);
        assertThatThrownBy(() -> guarded.deleteMine(listed.id(), RIVAL))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(404));

        blockedProducts.add(listed.id());
        assertThatThrownBy(() -> guarded.deleteMine(listed.id(), OWNER))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getMessageKey()).isEqualTo("commerce.product.has_open_orders");
                });

        blockedProducts.clear();
        guarded.deleteMine(listed.id(), OWNER);
        assertThat(products.contains(listed.id())).isFalse();
    }

    @Test
    void showcaseVideoValidatesVideoAssetOwnershipAndTriggersReviewWhenModifiedOnListedProduct() {
        java.util.Set<Long> checkedImages = new java.util.LinkedHashSet<>();
        java.util.Set<Long> checkedVideos = new java.util.LinkedHashSet<>();
        java.util.Set<Long> syncedAssets = new java.util.LinkedHashSet<>();

        var accessPort = new com.eypasoft.euframe.commerce.product.application.port.out.ProductImageAccessPort() {
            @Override
            public void requireUsable(long actorId, java.util.Set<Long> assetIds, java.util.Set<Long> retained) {
                checkedImages.clear();
                checkedImages.addAll(assetIds);
            }

            @Override
            public void requireUsableVideos(long actorId, java.util.Set<Long> assetIds, java.util.Set<Long> retained) {
                checkedVideos.clear();
                checkedVideos.addAll(assetIds);
            }
        };
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, OWNER);
        MerchantProductService mediaAware = new MerchantProductService(
                products,
                merchants.workspace(),
                categories,
                settings,
                new ProductDescriptionService(
                        new com.eypasoft.euframe.commerce.product.adapter.out.sanitization.JsoupProductDescriptionSanitizer(),
                        mock(com.eypasoft.euframe.commerce.product.application.port.out.ProductImageAccessPort.class),
                        mock(com.eypasoft.euframe.commerce.product.application.port.out.ProductDescriptionImages.class)),
                new ProductMediaAssetService(accessPort, (productId, assetIds) -> {
                    syncedAssets.clear();
                    syncedAssets.addAll(assetIds);
                }),
                productId -> false,
                Clock.fixed(NOW, ZoneOffset.UTC));

        when(settings.requireProductReview()).thenReturn(false);
        ProductView created = mediaAware.createWorkspace(
                OWNER,
                new ProductListing("限定桌游礼盒", null, null, "/api/v1/media/101/content", null),
                new ProductMedia("/api/v1/media/202/content",
                        java.util.List.of("/api/v1/media/101/content"), java.util.List.of()),
                java.util.List.of(new MerchantProductService.WorkspaceSkuCommand(
                        null, "BG-01", "首发版", new BigDecimal("199.00"), null, null, 30, null, true)),
                true);

        assertThat(created.status()).isEqualTo(ProductStatus.LISTED);
        assertThat(created.videoUrl()).isEqualTo("/api/v1/media/202/content");
        assertThat(checkedImages).containsExactly(101L);
        assertThat(checkedVideos).containsExactly(202L);
        assertThat(syncedAssets).containsExactlyInAnyOrder(101L, 202L);

        when(settings.requireProductReview()).thenReturn(true);
        long skuId = created.skus().getFirst().id();
        ProductView repricedOnly = mediaAware.updateWorkspace(
                created.id(),
                OWNER,
                new ProductListing("限定桌游礼盒", null, null, "/api/v1/media/101/content", null),
                new ProductMedia("/api/v1/media/202/content",
                        java.util.List.of("/api/v1/media/101/content"), java.util.List.of()),
                java.util.List.of(new MerchantProductService.WorkspaceSkuCommand(
                        skuId, "BG-01", "首发版", new BigDecimal("189.00"), null, null, 25, null, true)),
                false);
        assertThat(repricedOnly.status()).isEqualTo(ProductStatus.LISTED);

        ProductView videoChanged = mediaAware.updateWorkspace(
                created.id(),
                OWNER,
                new ProductListing("限定桌游礼盒", null, null, "/api/v1/media/101/content", null),
                new ProductMedia("/api/v1/media/203/content",
                        java.util.List.of("/api/v1/media/101/content"), java.util.List.of()),
                java.util.List.of(new MerchantProductService.WorkspaceSkuCommand(
                        skuId, "BG-01", "首发版", new BigDecimal("189.00"), null, null, 25, null, true)),
                false);
        assertThat(videoChanged.status()).isEqualTo(ProductStatus.IN_REVIEW);
        assertThat(videoChanged.videoUrl()).isEqualTo("/api/v1/media/203/content");
        assertThat(syncedAssets).containsExactlyInAnyOrder(101L, 203L);

        assertThatThrownBy(() -> mediaAware.createWorkspace(
                OWNER,
                new ProductListing("协议相对注入探测", null, null, "//attacker.example/cover.png", null),
                ProductMedia.empty(),
                java.util.List.of(new MerchantProductService.WorkspaceSkuCommand(
                        null, "BG-02", "首发版", new BigDecimal("99.00"), null, null, 10, null, true)),
                false))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(400));

        assertThatThrownBy(() -> mediaAware.createWorkspace(
                OWNER,
                new ProductListing("参数绕过探测", null, null, "/api/v1/media/101/content", null),
                new ProductMedia("/api/v1/media/999/content?bypass=1", java.util.List.of(), java.util.List.of()),
                java.util.List.of(new MerchantProductService.WorkspaceSkuCommand(
                        null, "BG-03", "首发版", new BigDecimal("99.00"), null, null, 10, null, true)),
                false))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(400));

        // 回归校验：saveSku 更新既有规格图时不得因可变 ProductSku 浅拷贝把攻击者的新资产混入 retainedAssetIds
        java.util.Set<Long> retainedSeenOnSkuEdit = new java.util.LinkedHashSet<>();
        MerchantProductService skuIsolationService = new MerchantProductService(
                products,
                new MerchantStorageStub(MERCHANT, OWNER).workspace(),
                categories,
                settings,
                new ProductDescriptionService(
                        new com.eypasoft.euframe.commerce.product.adapter.out.sanitization.JsoupProductDescriptionSanitizer(),
                        mock(com.eypasoft.euframe.commerce.product.application.port.out.ProductImageAccessPort.class),
                        mock(com.eypasoft.euframe.commerce.product.application.port.out.ProductDescriptionImages.class)),
                new ProductMediaAssetService(
                        new com.eypasoft.euframe.commerce.product.application.port.out.ProductImageAccessPort() {
                            @Override
                            public void requireUsable(long actorId, java.util.Set<Long> assetIds, java.util.Set<Long> retained) {
                                retainedSeenOnSkuEdit.clear();
                                retainedSeenOnSkuEdit.addAll(retained);
                                for (Long id : assetIds) {
                                    if (id == 888L && !retained.contains(id)) {
                                        throw new BusinessException(403, "commerce.product.description_image_forbidden", "商品详情图片不属于当前账号");
                                    }
                                }
                            }
                        },
                        (pid, ids) -> { }),
                productId -> false,
                Clock.fixed(NOW, ZoneOffset.UTC));

        ProductView draftForSkuIsolation = skuIsolationService.createWorkspace(
                OWNER,
                new ProductListing("规格图隔离测试盒", null, null, null, null),
                ProductMedia.empty(),
                java.util.List.of(new MerchantProductService.WorkspaceSkuCommand(
                        null, "BG-ISO", "首发版", new BigDecimal("189.00"), null, null, 25, null, true)),
                false);
        long draftSkuId = draftForSkuIsolation.skus().getFirst().id();
        assertThatThrownBy(() -> skuIsolationService.saveSku(
                draftForSkuIsolation.id(),
                OWNER,
                new MerchantProductService.SkuCommand(
                        draftSkuId, "BG-ISO", "首发版", new BigDecimal("189.00"), null, null, 25, 0,
                        "/api/v1/media/888/content")))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(403));
        assertThat(retainedSeenOnSkuEdit).doesNotContain(888L);
    }
}
