package com.eypasoft.euframe.commerce.evaluation.application;

import com.eypasoft.euframe.commerce.application.port.in.EvaluationModerationView;
import com.eypasoft.euframe.commerce.application.port.in.ModerateEvaluationUseCase;
import com.eypasoft.euframe.commerce.domain.EvaluationVisibility;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationImages;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationSentiment;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationSummary;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.product.application.InMemoryProducts;
import com.eypasoft.euframe.commerce.product.application.StorefrontReadExecutorConfig;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.commerce.product.domain.ProductMedia;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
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

/**
 * 店面、商户、平台三个视角怎么看同一批评价。
 *
 * <p>三者读的是同一张表，差别全在「谁能看见什么」：店面与商户看不到被屏蔽的评价、
 * 看不到匿名评价的作者；平台两样都看得到。这些差别正是最容易在某个入口漏掉的东西。</p>
 */
class EvaluationServicesTest {

    private static final long MERCHANT = 11L;
    private static final long SHOPKEEPER = 12L;
    private static final long OTHER_MERCHANT = 13L;
    private static final long AUTHOR = 21L;
    private static final long OTHER_AUTHOR = 22L;
    private static final long ADMIN = 99L;
    private static final Instant NOW = Instant.parse("2026-09-24T08:00:00Z");

    private InMemoryProducts products;
    private InMemoryEvaluations evaluations;
    private RuntimeSettingsProvider settings;
    private IdentityAccountDirectory accounts;
    private EvaluationViewAssembler views;
    private Clock clock;

    @BeforeEach
    void setUp() {
        clock = Clock.fixed(NOW, ZoneOffset.UTC);
        products = new InMemoryProducts();
        evaluations = new InMemoryEvaluations(products);
        settings = mock(RuntimeSettingsProvider.class);
        when(settings.mallEnabled()).thenReturn(true);
        accounts = mock(IdentityAccountDirectory.class);
        Map<Long, IdentityAccountView> directory = Map.of(
                AUTHOR, new IdentityAccountView(AUTHOR, "pipbuck", "小皮", "/api/v1/media/9001/content",
                        null, "USER", 1, 1L, 3),
                OTHER_AUTHOR, new IdentityAccountView(OTHER_AUTHOR, "starlight", "星辉", null,
                        null, "USER", 1, 1L, 4),
                ADMIN, new IdentityAccountView(ADMIN, "celestia", "总编管理", null,
                        null, "ADMIN", 1, 1L, 6)
        );
        when(accounts.findByIds(anyCollection())).thenAnswer(invocation -> {
            Collection<Long> ids = invocation.getArgument(0);
            java.util.Map<Long, IdentityAccountView> matched = new java.util.LinkedHashMap<>();
            for (Long id : ids) {
                IdentityAccountView account = directory.get(id);
                if (account != null) matched.put(id, account);
            }
            return matched;
        });
        views = new EvaluationViewAssembler(new InMemoryOrders(clock), products, accounts);
    }

    private Product product(long id, long merchantId, ProductStatus status) {
        String coverUrl = "/api/v1/media/50" + id + "/content";
        return products.seed(Product.rehydrate(id, merchantId,
                new ProductListing("亚克力立牌 " + id, null, null, coverUrl, null), ProductMedia.empty(),
                status, null, null, null, status.isPurchasable() ? NOW : null,
                List.of(ProductSku.create(null, "标准款", new SkuPricing(new BigDecimal("39.00"), null, null),
                        10, 0, null))));
    }

    /** 直接落一条评价；orderLineId 用递增的假 id，这些用例不关心订单本身。 */
    private ProductEvaluation evaluation(long productId, int score, boolean anonymous, List<String> images) {
        long lineId = 500L + evaluations.findForModeration(EvaluationVisibility.ALL, new PageWindow(0, 100))
                .totalElements();
        return evaluations.save(ProductEvaluation.submit(productId, lineId, AUTHOR, score, "评价 " + lineId,
                new EvaluationImages(images), anonymous, NOW));
    }

    /**
     * 落一条系统默认好评。本站还没有生成它的入口（今天只来自旧站导入），所以直接按存储形态重建；
     * id 从 9000 起，避开替身为新评价分配的序号。
     */
    private ProductEvaluation systemDefault(long productId, Instant createdAt) {
        long id = 9000L + evaluations.findForModeration(EvaluationVisibility.ALL, new PageWindow(0, 100))
                .totalElements();
        return evaluations.save(ProductEvaluation.rehydrate(id, productId, null, AUTHOR, 5, null,
                EvaluationImages.none(), false, true, createdAt, null, null));
    }

    private StorefrontEvaluationService storefront() {
        return new StorefrontEvaluationService(evaluations, products, settings, views);
    }

    private MerchantEvaluationService merchantService(MerchantStorageStub merchants) {
        return new MerchantEvaluationService(evaluations, products,
                new MerchantWorkspaceService(merchants, merchants.directory()),
                views, clock);
    }

    private EvaluationModerationService moderation() {
        return new EvaluationModerationService(evaluations, views, clock);
    }

    // ------------------------------------------------------------------
    // 店面
    // ------------------------------------------------------------------

    @Test
    void neverSendsTheAuthorOfAnAnonymousEvaluationToTheStorefront() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        evaluation(1L, 5, true, List.of());
        evaluation(1L, 4, false, List.of());

        List<EvaluationView> page = storefront().list(1L, EvaluationFilter.ALL, new PageWindow(0, 10)).content();

        // 服务端根本不下发匿名评价的作者，而不是下发了再让前端藏
        assertThat(page).filteredOn(view -> view.evaluation().anonymous())
                .allSatisfy(view -> assertThat(view.author()).isNull());
        assertThat(page).filteredOn(view -> !view.evaluation().anonymous())
                .allSatisfy(view -> assertThat(view.author().displayName()).isEqualTo("小皮"));
    }

    @Test
    void leavesHiddenEvaluationsOutOfBothTheListAndTheSummary() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        evaluation(1L, 5, false, List.of());
        ProductEvaluation abusive = evaluation(1L, 1, false, List.of());
        abusive.hide(ADMIN, "人身攻击", NOW);
        evaluations.save(abusive);

        assertThat(storefront().list(1L, EvaluationFilter.ALL, new PageWindow(0, 10)).content()).hasSize(1);
        EvaluationSummary summary = storefront().summary(1L);
        // 屏蔽的评价若还算进平均分，买家会看到一个与列表对不上的数字
        assertThat(summary.total()).isEqualTo(1);
        assertThat(summary.averageScore()).isEqualByComparingTo("5.0");
    }

    @Test
    void filtersBySentimentBandAndByPhotos() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        evaluation(1L, 5, false, List.of("https://cdn.example.com/a.jpg"));
        evaluation(1L, 3, false, List.of());
        evaluation(1L, 1, false, List.of());

        StorefrontEvaluationService service = storefront();
        PageWindow window = new PageWindow(0, 10);
        assertThat(service.list(1L, EvaluationFilter.POSITIVE, window).content())
                .extracting(view -> view.evaluation().sentiment()).containsOnly(EvaluationSentiment.POSITIVE);
        assertThat(service.list(1L, EvaluationFilter.NEUTRAL, window).content()).hasSize(1);
        assertThat(service.list(1L, EvaluationFilter.NEGATIVE, window).content()).hasSize(1);
        assertThat(service.list(1L, EvaluationFilter.WITH_IMAGES, window).content()).hasSize(1);
    }

    @Test
    void hidesEvaluationsOfProductsThatAreNotOnSale() {
        product(1L, MERCHANT, ProductStatus.DELISTED);
        evaluation(1L, 5, false, List.of());

        // 商品对买家"不存在"，挂在它下面的评价也不该从旁门露出来
        assertThatThrownBy(() -> storefront().list(1L, EvaluationFilter.ALL, new PageWindow(0, 10)))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getStatus()).isEqualTo(404);
        assertThatThrownBy(() -> storefront().summary(1L)).isInstanceOf(BusinessException.class);
    }

    @Test
    void goesDarkWithTheRestOfTheMallWhenTheMallIsClosed() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        when(settings.mallEnabled()).thenReturn(false);

        assertThatThrownBy(() -> storefront().summary(1L))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getStatus()).isEqualTo(403);
    }

    @Test
    void showsBuyerProfileForSystemDefaultWhileKeepingAnonymousEvaluationPrivate() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        evaluation(1L, 5, true, List.of());
        systemDefault(1L, NOW);

        List<EvaluationView> list = storefront().list(1L, EvaluationFilter.ALL, new PageWindow(0, 10)).content();
        assertThat(list).hasSize(2);
        EvaluationView anonymousWritten = list.get(0);
        assertThat(anonymousWritten.evaluation().anonymous()).isTrue();
        assertThat(anonymousWritten.author()).isNull();

        EvaluationView visibleDefaultBuyer = list.get(1);
        assertThat(visibleDefaultBuyer.evaluation().systemDefault()).isTrue();
        assertThat(visibleDefaultBuyer.author()).isNotNull();
        assertThat(visibleDefaultBuyer.author().displayName()).isEqualTo("小皮");
        assertThat(visibleDefaultBuyer.author().avatar()).isEqualTo("/api/v1/media/9001/content");
    }

    @Test
    void listsWhatBuyersWroteBeforeSystemDefaultsAndCountsTheDefaultsSeparately() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        ProductEvaluation written = evaluation(1L, 4, false, List.of());
        // 默认好评更新，也排在买家写的评价后面：几十条默认好评不该把真评价挤出第一页
        systemDefault(1L, NOW.plusSeconds(3600));

        assertThat(storefront().list(1L, EvaluationFilter.ALL, new PageWindow(0, 10)).content())
                .extracting(view -> view.evaluation().systemDefault()).containsExactly(false, true);
        assertThat(storefront().list(1L, EvaluationFilter.ALL, new PageWindow(0, 10)).content().getFirst()
                .evaluation().id()).isEqualTo(written.id());
        EvaluationSummary summary = storefront().summary(1L);
        assertThat(summary.total()).isEqualTo(2);
        assertThat(summary.countOf(EvaluationSentiment.POSITIVE)).isEqualTo(2);
        assertThat(summary.systemDefaults()).isEqualTo(1);
    }

    // ------------------------------------------------------------------
    // 商户
    // ------------------------------------------------------------------

    @Test
    void keepsSystemDefaultsOutOfTheShopsReplyQueueAndRefusesToReplyToThem() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        ProductEvaluation automatic = systemDefault(1L, NOW);
        MerchantEvaluationService service = merchantService(new MerchantStorageStub(MERCHANT, SHOPKEEPER));

        // 全部里看得到（它确实出现在商品页上），但不算待回复——买家什么也没说
        List<EvaluationView> all = service.list(SHOPKEEPER, ReplyFilter.ALL, new PageWindow(0, 10)).content();
        assertThat(all).singleElement().satisfies(view -> {
            assertThat(view.evaluation().systemDefault()).isTrue();
            assertThat(view.author()).isNotNull();
            assertThat(view.author().displayName()).isEqualTo("小皮");
        });
        assertThat(service.list(SHOPKEEPER, ReplyFilter.UNREPLIED, new PageWindow(0, 10)).content()).isEmpty();
        assertThatThrownBy(() -> service.reply(SHOPKEEPER, automatic.id(), "谢谢支持"))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getStatus()).isEqualTo(409);
    }

    @Test
    void showsAMerchantOnlyTheEvaluationsOfItsOwnProducts() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        product(2L, OTHER_MERCHANT, ProductStatus.LISTED);
        evaluation(1L, 5, false, List.of());
        evaluation(2L, 1, false, List.of());

        List<EvaluationView> page = merchantService(new MerchantStorageStub(MERCHANT, SHOPKEEPER))
                .list(SHOPKEEPER, ReplyFilter.ALL, new PageWindow(0, 10)).content();

        assertThat(page).extracting(view -> view.evaluation().productId()).containsExactly(1L);
        assertThat(page.getFirst().productTitle()).isEqualTo("亚克力立牌 1");
    }

    @Test
    void keepsAnonymousAuthorsAnonymousEvenToTheMerchant() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        evaluation(1L, 2, true, List.of());

        List<EvaluationView> page = merchantService(new MerchantStorageStub(MERCHANT, SHOPKEEPER))
                .list(SHOPKEEPER, ReplyFilter.ALL, new PageWindow(0, 10)).content();

        // 给差评的匿名买家若对商户可见，匿名就失去了意义
        assertThat(page.getFirst().author()).isNull();
    }

    @Test
    void letsTheShopReplyOnceToItsOwnEvaluations() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        ProductEvaluation evaluation = evaluation(1L, 2, false, List.of());
        MerchantEvaluationService service = merchantService(new MerchantStorageStub(MERCHANT, SHOPKEEPER));

        EvaluationView replied = service.reply(SHOPKEEPER, evaluation.id(), "已补发配件，抱歉");

        assertThat(replied.evaluation().reply().content()).isEqualTo("已补发配件，抱歉");
        assertThat(replied.evaluation().reply().repliedAt()).isEqualTo(NOW);
        assertThat(service.list(SHOPKEEPER, ReplyFilter.UNREPLIED, new PageWindow(0, 10)).content()).isEmpty();
    }

    @Test
    void cannotReplyToAnotherShopsEvaluationOrToAHiddenOne() {
        product(2L, OTHER_MERCHANT, ProductStatus.LISTED);
        ProductEvaluation elsewhere = evaluation(2L, 1, false, List.of());
        product(1L, MERCHANT, ProductStatus.LISTED);
        ProductEvaluation hidden = evaluation(1L, 1, false, List.of());
        hidden.hide(ADMIN, "广告引流", NOW);
        evaluations.save(hidden);
        MerchantEvaluationService service = merchantService(new MerchantStorageStub(MERCHANT, SHOPKEEPER));

        // 两种情况都与不存在同样是 404：前者 403 会确认"这条评价存在"
        assertThatThrownBy(() -> service.reply(SHOPKEEPER, elsewhere.id(), "你好"))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getStatus()).isEqualTo(404);
        assertThatThrownBy(() -> service.reply(SHOPKEEPER, hidden.id(), "你好"))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getStatus()).isEqualTo(404);
    }

    @Test
    void aSuspendedShopCanReadItsEvaluationsButNotReply() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        ProductEvaluation evaluation = evaluation(1L, 3, false, List.of());
        MerchantEvaluationService service = merchantService(
                new MerchantStorageStub(MERCHANT, SHOPKEEPER, MerchantStatus.SUSPENDED));

        assertThat(service.list(SHOPKEEPER, ReplyFilter.ALL, new PageWindow(0, 10)).content()).hasSize(1);
        assertThatThrownBy(() -> service.reply(SHOPKEEPER, evaluation.id(), "你好"))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getStatus()).isEqualTo(403);
    }

    // ------------------------------------------------------------------
    // 平台
    // ------------------------------------------------------------------

    @Test
    void revealsTheAuthorOfAnAnonymousEvaluationToThePlatform() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        evaluation(1L, 1, true, List.of());

        EvaluationModerationView view = moderation().list(EvaluationVisibility.ALL, new PageWindow(0, 10))
                .content().getFirst();

        // 匿名只对公众匿名：违规内容平台要追得到人，同时要知道它在前台是匿名的
        assertThat(view.authorName()).isEqualTo("小皮");
        assertThat(view.anonymous()).isTrue();
        assertThat(view.productTitle()).isEqualTo("亚克力立牌 1");
    }

    @Test
    void showsThePlatformWhoIsBehindASystemDefault() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        systemDefault(1L, NOW);

        EvaluationModerationView view = moderation().list(EvaluationVisibility.ALL, new PageWindow(0, 10))
                .content().getFirst();

        assertThat(view.systemDefault()).isTrue();
        assertThat(view.authorName()).isEqualTo("小皮");
    }

    @Test
    void hidesAndRestoresWithTheActorAndReasonOnRecord() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        ProductEvaluation evaluation = evaluation(1L, 1, false, List.of());
        EvaluationModerationService service = moderation();

        EvaluationModerationView hidden = service.hide(evaluation.id(), ADMIN, "广告引流");
        assertThat(hidden.hidden()).isTrue();
        assertThat(hidden.hiddenBy()).isEqualTo(ADMIN);
        assertThat(hidden.hiddenByName()).isEqualTo("总编管理");
        assertThat(hidden.hiddenReason()).isEqualTo("广告引流");
        assertThat(hidden.productCoverUrl()).isEqualTo("/api/v1/media/501/content");
        assertThat(service.list(EvaluationVisibility.HIDDEN, new PageWindow(0, 10)).content()).hasSize(1);

        EvaluationModerationView restored = service.unhide(evaluation.id());
        assertThat(restored.hidden()).isFalse();
        assertThat(restored.hiddenByName()).isNull();
        assertThat(service.list(EvaluationVisibility.HIDDEN, new PageWindow(0, 10)).content()).isEmpty();
    }

    @Test
    void filtersModerationDeskByFocusKeywordProductAndBuyer() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        product(2L, OTHER_MERCHANT, ProductStatus.LISTED);

        ProductEvaluation negativeWithReply = evaluations.save(ProductEvaluation.submit(
                1L, 601L, AUTHOR, 1, "外盒压瘪掉漆了", EvaluationImages.none(), true, NOW
        ));
        negativeWithReply.reply("已补发顺丰配件", NOW.plusSeconds(30));
        evaluations.save(negativeWithReply);

        ProductEvaluation positiveWithPhoto = evaluations.save(ProductEvaluation.submit(
                1L, 602L, OTHER_AUTHOR, 5, "黑胶盘面很通透",
                new EvaluationImages(List.of("https://cdn.example.com/unboxing.jpg")), false, NOW.plusSeconds(60)
        ));
        evaluations.save(ProductEvaluation.submit(
                2L, 603L, OTHER_AUTHOR, 4, "徽章不错", EvaluationImages.none(), false, NOW.plusSeconds(90)
        ));

        EvaluationModerationService service = moderation();
        PageWindow window = new PageWindow(0, 10);

        assertThat(service.list(new ModerateEvaluationUseCase.Query(
                EvaluationVisibility.ALL, ModerateEvaluationUseCase.ModerationFocus.NEGATIVE, null, null, null
        ), window).content())
                .extracting(EvaluationModerationView::id)
                .containsExactly(negativeWithReply.id());

        assertThat(service.list(new ModerateEvaluationUseCase.Query(
                EvaluationVisibility.ALL, ModerateEvaluationUseCase.ModerationFocus.WITH_IMAGES, null, null, null
        ), window).content())
                .extracting(EvaluationModerationView::id)
                .containsExactly(positiveWithPhoto.id());

        assertThat(service.list(new ModerateEvaluationUseCase.Query(
                EvaluationVisibility.ALL, ModerateEvaluationUseCase.ModerationFocus.ALL, "顺丰配件", null, null
        ), window).content())
                .extracting(EvaluationModerationView::id)
                .containsExactly(negativeWithReply.id());

        assertThat(service.list(new ModerateEvaluationUseCase.Query(
                EvaluationVisibility.ALL, ModerateEvaluationUseCase.ModerationFocus.ALL, null, 1L, OTHER_AUTHOR
        ), window).content())
                .extracting(EvaluationModerationView::id)
                .containsExactly(positiveWithPhoto.id());
    }

    @Test
    void reportsAMissingEvaluationAsNotFound() {
        assertThatThrownBy(() -> moderation().hide(404L, ADMIN, "理由"))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getStatus()).isEqualTo(404);
    }

    // ------------------------------------------------------------------
    // 并发只读扇出、空页短路与事务写路径串行回退
    // ------------------------------------------------------------------

    @Test
    void assemblerRunsLookupsConcurrentlyOutsideTransactionAndMatchesSequentialOutput() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        ProductEvaluation evaluated = evaluation(1L, 5, false, List.of());

        List<EvaluationView> sequentialMerchant = views.forMerchant(List.of(evaluated));
        List<EvaluationView> sequentialStorefront = views.forStorefront(List.of(evaluated));

        CountDownLatch threeWayBarrier = new CountDownLatch(3);
        Set<String> threeWayThreads = ConcurrentHashMap.newKeySet();

        OrderPersistencePort concurrentOrders = mock(OrderPersistencePort.class);
        when(concurrentOrders.findSkuNamesByLineIds(anyCollection())).thenAnswer(inv -> {
            awaitBarrier(threeWayBarrier, threeWayThreads);
            return Map.of(evaluated.orderLineId(), "标准款");
        });

        IdentityAccountDirectory concurrentAccounts = mock(IdentityAccountDirectory.class);
        when(concurrentAccounts.findByIds(anyCollection())).thenAnswer(inv -> {
            awaitBarrier(threeWayBarrier, threeWayThreads);
            return accounts.findByIds(inv.getArgument(0));
        });

        ProductPersistencePort concurrentProducts = mock(ProductPersistencePort.class);
        when(concurrentProducts.findBriefs(anyCollection())).thenAnswer(inv -> {
            awaitBarrier(threeWayBarrier, threeWayThreads);
            return products.findBriefs(inv.getArgument(0));
        });

        ExecutorService executor = new StorefrontReadExecutorConfig().storefrontReadExecutor(6, 16);
        try {
            EvaluationViewAssembler parallelMerchantAssembler = new EvaluationViewAssembler(
                    concurrentOrders, concurrentProducts, concurrentAccounts, executor);
            List<EvaluationView> parallelMerchant = parallelMerchantAssembler.forMerchant(List.of(evaluated));

            assertThat(parallelMerchant).hasSize(1);
            assertThat(parallelMerchant.getFirst().skuName()).isEqualTo("标准款");
            assertThat(parallelMerchant.getFirst().author()).isEqualTo(sequentialMerchant.getFirst().author());
            assertThat(parallelMerchant.getFirst().productTitle()).isEqualTo(sequentialMerchant.getFirst().productTitle());
            assertThat(threeWayThreads).hasSize(3)
                    .allSatisfy(name -> assertThat(name).startsWith("storefront-read-"));

            CountDownLatch twoWayBarrier = new CountDownLatch(2);
            Set<String> twoWayThreads = ConcurrentHashMap.newKeySet();

            OrderPersistencePort storefrontOrders = mock(OrderPersistencePort.class);
            when(storefrontOrders.findSkuNamesByLineIds(anyCollection())).thenAnswer(inv -> {
                awaitBarrier(twoWayBarrier, twoWayThreads);
                return Map.of();
            });
            IdentityAccountDirectory storefrontAccounts = mock(IdentityAccountDirectory.class);
            when(storefrontAccounts.findByIds(anyCollection())).thenAnswer(inv -> {
                awaitBarrier(twoWayBarrier, twoWayThreads);
                return accounts.findByIds(inv.getArgument(0));
            });
            ProductPersistencePort storefrontProducts = mock(ProductPersistencePort.class);

            EvaluationViewAssembler parallelStorefrontAssembler = new EvaluationViewAssembler(
                    storefrontOrders, storefrontProducts, storefrontAccounts, executor);
            List<EvaluationView> parallelStorefront = parallelStorefrontAssembler.forStorefront(List.of(evaluated));

            assertThat(parallelStorefront).isEqualTo(sequentialStorefront);
            assertThat(twoWayThreads).hasSize(2)
                    .allSatisfy(name -> assertThat(name).startsWith("storefront-read-"));
            verify(storefrontProducts, never()).findBriefs(anyCollection());
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void assemblerShortCircuitsEmptyPageWithoutSchedulingWorkerTasks() {
        OrderPersistencePort mockOrders = mock(OrderPersistencePort.class);
        ProductPersistencePort mockProducts = mock(ProductPersistencePort.class);
        IdentityAccountDirectory mockAccounts = mock(IdentityAccountDirectory.class);
        Executor rejectingExecutor = command -> {
            throw new AssertionError("Empty evaluation page must not schedule worker tasks");
        };

        EvaluationViewAssembler assembler = new EvaluationViewAssembler(
                mockOrders, mockProducts, mockAccounts, rejectingExecutor);

        assertThat(assembler.forStorefront(List.of())).isEmpty();
        assertThat(assembler.forMerchant(List.of())).isEmpty();
        assertThat(assembler.forModeration(List.of())).isEmpty();
        verify(mockOrders, never()).findSkuNamesByLineIds(anyCollection());
        verify(mockAccounts, never()).findByIds(anyCollection());
        verify(mockProducts, never()).findBriefs(anyCollection());
    }

    @Test
    void transactionalWriteFlowsRunAssemblerSequentiallyOnCallingThread() {
        product(1L, MERCHANT, ProductStatus.LISTED);
        ProductEvaluation evaluated = evaluation(1L, 2, false, List.of());

        Executor rejectingExecutor = command -> {
            throw new AssertionError("Transactional write flow must not dispatch assembler reads to worker threads");
        };
        EvaluationViewAssembler singleThreadedInTx = new EvaluationViewAssembler(
                new InMemoryOrders(clock), products, accounts, rejectingExecutor);

        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, SHOPKEEPER);
        MerchantEvaluationService merchantService = new MerchantEvaluationService(
                evaluations, products, new MerchantWorkspaceService(merchants, merchants.directory()),
                singleThreadedInTx, clock);
        EvaluationModerationService moderationService = new EvaluationModerationService(
                evaluations, singleThreadedInTx, clock);

        boolean previousTxState = TransactionSynchronizationManager.isActualTransactionActive();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            EvaluationView replied = merchantService.reply(SHOPKEEPER, evaluated.id(), "已补发配件");
            assertThat(replied.evaluation().reply().content()).isEqualTo("已补发配件");
            assertThat(replied.author().displayName()).isEqualTo("小皮");

            EvaluationModerationView hidden = moderationService.hide(evaluated.id(), ADMIN, "广告引流");
            assertThat(hidden.hidden()).isTrue();
            assertThat(hidden.hiddenByName()).isEqualTo("总编管理");

            EvaluationModerationView unhidden = moderationService.unhide(evaluated.id());
            assertThat(unhidden.hidden()).isFalse();
            assertThat(unhidden.hiddenByName()).isNull();
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(previousTxState);
        }
    }

    @Test
    void evaluationListMethodsHaveNoOuterTransactionalAnnotationWhileWriteMethodsRemainTransactional()
            throws NoSuchMethodException {
        assertThat(StorefrontEvaluationService.class.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(StorefrontEvaluationService.class
                .getMethod("list", long.class, EvaluationFilter.class, PageWindow.class)
                .isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(StorefrontEvaluationService.class.getMethod("summary", long.class)
                .isAnnotationPresent(Transactional.class)).isTrue();

        assertThat(MerchantEvaluationService.class.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(MerchantEvaluationService.class
                .getMethod("list", long.class, ReplyFilter.class, PageWindow.class)
                .isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(MerchantEvaluationService.class.getMethod("reply", long.class, long.class, String.class)
                .isAnnotationPresent(Transactional.class)).isTrue();

        assertThat(EvaluationModerationService.class.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(EvaluationModerationService.class
                .getMethod("list", EvaluationVisibility.class, PageWindow.class)
                .isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(EvaluationModerationService.class
                .getMethod("list", ModerateEvaluationUseCase.Query.class, PageWindow.class)
                .isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(EvaluationModerationService.class.getMethod("hide", long.class, long.class, String.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
        assertThat(EvaluationModerationService.class.getMethod("unhide", long.class)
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
