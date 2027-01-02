package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.common.MallAvailabilityGuard;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductCategoryPersistencePort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductCategory;
import com.eypasoft.euframe.common.concurrent.ParallelReads;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.stream.Stream;
import java.util.stream.Collectors;

/**
 * 面向游客和买家的店面只读查询，仅返回当前可公开销售的商品。
 */
@Service
public class StorefrontService {

    private final ProductPersistencePort products;
    private final ProductCategoryPersistencePort categories;
    private final MerchantDirectory merchants;
    private final RuntimeSettingsProvider runtimeSettings;
    private final ProductDiscountService discounts;
    private final Executor readExecutor;

    public StorefrontService(ProductPersistencePort products,
                             ProductCategoryPersistencePort categories,
                             MerchantDirectory merchants,
                             RuntimeSettingsProvider runtimeSettings,
                             ProductDiscountService discounts) {
        this(products, categories, merchants, runtimeSettings, discounts, Runnable::run);
    }

    @Autowired
    public StorefrontService(ProductPersistencePort products,
                             ProductCategoryPersistencePort categories,
                             MerchantDirectory merchants,
                             RuntimeSettingsProvider runtimeSettings,
                             ProductDiscountService discounts,
                             @Qualifier(StorefrontReadExecutorConfig.BEAN_NAME) Executor readExecutor) {
        this.products = products;
        this.categories = categories;
        this.merchants = merchants;
        this.runtimeSettings = runtimeSettings;
        this.discounts = discounts;
        this.readExecutor = Objects.requireNonNull(readExecutor, "readExecutor");
    }

    /**
     * 店面列表。
     *
     * @param categoryId 为 null 时不限分类；传根分类时自动带上它启用中的子分类——
     *                   选中「饰品/挂件」必须能看到「徽章/吧唧」，否则根分类这个货架
     *                   就只剩直挂的商品，子分类下的全被藏起来了
     * @param keyword    为 null 时不搜；按标题/副标题模糊匹配
     */
    public PageResult<StorefrontProductCardView> list(Long categoryId, String keyword, StorefrontSort sort,
                                                      PageWindow window) {
        return list(null, categoryId, keyword, sort, StorefrontFilter.NONE, window);
    }

    public PageResult<StorefrontProductCardView> list(Long merchantId, Long categoryId, String keyword,
                                                      StorefrontSort sort, PageWindow window) {
        return list(merchantId, categoryId, keyword, sort, StorefrontFilter.NONE, window);
    }

    public PageResult<StorefrontProductCardView> list(Long merchantId, Long categoryId, String keyword,
                                                      StorefrontSort sort, StorefrontFilter filter, PageWindow window) {
        MallAvailabilityGuard.requireEnabled(runtimeSettings);
        if (merchantId != null) merchants.requireActive(merchantId);
        StorefrontFilter effectiveFilter = filter == null ? StorefrontFilter.NONE : filter;
        PageResult<ProductPersistencePort.ProductCard> page =
                products.findListedCards(merchantId, expandCategory(categoryId), keyword, sort, effectiveFilter, window);
        if (page.content().isEmpty()) {
            return page.map(card -> toCardView(card, Map.of(), Map.of()));
        }
        // 一次取齐本页涉及的卖家名片与有效折扣，并行执行而不是串行等待
        List<Long> merchantIds = page.content().stream()
                .map(ProductPersistencePort.ProductCard::merchantId)
                .distinct()
                .toList();
        List<Long> productIds = page.content().stream()
                .map(ProductPersistencePort.ProductCard::id)
                .toList();
        var sellersFuture = ParallelReads.supply(() -> merchants.summariesOf(merchantIds), readExecutor);
        var salesFuture = ParallelReads.supply(() -> discounts.activeDiscountsOf(productIds), readExecutor);
        ParallelReads.awaitAll(sellersFuture, salesFuture);
        Map<Long, MerchantSummary> sellers = sellersFuture.join();
        Map<Long, ProductDiscount> sales = salesFuture.join();
        return page.map(card -> toCardView(card, sellers, sales));
    }

    /**
     * 把筛选分类展开成平铺的 id 列表：根分类 → [根 + 启用中的子分类]，子分类 → 精确匹配。
     * 分类是运营级小数据，在内存里展开；不为它给存储端口单加一种子树查询。
     */
    private List<Long> expandCategory(Long categoryId) {
        if (categoryId == null) return null;
        List<ProductCategory> active = categories.findActive();
        boolean isRoot = active.stream().anyMatch(c -> c.id() == categoryId && c.isRoot());
        if (!isRoot) return List.of(categoryId);
        return Stream.concat(Stream.of(categoryId), active.stream()
                        .filter(c -> Objects.equals(c.parentId(), categoryId))
                        .map(ProductCategory::id))
                .toList();
    }

    /** 商品详情。非在售商品对买家等同于不存在。 */
    public StorefrontProductView get(long productId) {
        MallAvailabilityGuard.requireEnabled(runtimeSettings);
        Product product = products.findById(productId)
                .filter(candidate -> candidate.status().isPurchasable())
                .orElseThrow(() -> new BusinessException(404, "commerce.product.not_found", "商品不存在"));
        var merchantFuture = ParallelReads.supply(() -> merchants.requireActive(product.merchantId()), readExecutor);
        var salesFuture = ParallelReads.supply(() -> discounts.activeDiscountsOf(List.of(product.id())), readExecutor);
        ParallelReads.awaitAll(merchantFuture, salesFuture);
        var merchant = merchantFuture.join();
        return toView(product, Map.of(merchant.id(), merchants.summaryOf(merchant)), salesFuture.join());
    }

    /** 上新三件、活动三件、最多四个类目各两件；所有价格沿用商品详情的折扣规则。 */
    public StorefrontDiscoveryView discovery() {
        MallAvailabilityGuard.requireEnabled(runtimeSettings);
        var arrivalIdsFuture = ParallelReads.supply(() -> products.findAvailableLatestIds(3), readExecutor);
        var previewsFuture = ParallelReads.supply(() -> products.findCategoryPreviews(4, 2), readExecutor);
        var promotedFuture = ParallelReads.supply(() -> discounts.promotedSales(3), readExecutor);
        var categoriesFuture = ParallelReads.supply(categories::findActive, readExecutor);
        ParallelReads.awaitAll(arrivalIdsFuture, previewsFuture, promotedFuture, categoriesFuture);
        var arrivalIds = arrivalIdsFuture.join();
        var previews = previewsFuture.join();
        var promoted = promotedFuture.join();
        var ids = Stream.of(
                        arrivalIds.stream(),
                        previews.stream().flatMap(preview -> preview.productIds().stream()),
                        promoted.stream().map(ProductDiscount::productId))
                .flatMap(s -> s)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return new StorefrontDiscoveryView(List.of(), List.of(), List.of());
        }
        var cards = products.findListedCardsByIds(ids);
        if (cards.isEmpty()) {
            return new StorefrontDiscoveryView(List.of(), List.of(), List.of());
        }
        List<Long> merchantIds = cards.stream()
                .map(ProductPersistencePort.ProductCard::merchantId)
                .distinct()
                .toList();
        List<Long> cardIds = cards.stream()
                .map(ProductPersistencePort.ProductCard::id)
                .toList();
        var sellersFuture = ParallelReads.supply(() -> merchants.summariesOf(merchantIds), readExecutor);
        var activeDiscountsFuture = ParallelReads.supply(() -> discounts.activeDiscountsOf(cardIds), readExecutor);
        ParallelReads.awaitAll(sellersFuture, activeDiscountsFuture);
        var sellers = sellersFuture.join();
        var activeDiscounts = activeDiscountsFuture.join();
        var views = cards.stream().collect(Collectors.toMap(
                ProductPersistencePort.ProductCard::id,
                card -> toCardView(card, sellers, activeDiscounts)));
        var activeCategories = categoriesFuture.join().stream()
                .collect(Collectors.toMap(ProductCategory::id, category -> category));
        var departments = previews.stream().filter(preview -> activeCategories.containsKey(preview.categoryId()))
                .map(preview -> new StorefrontDiscoveryView.Department(activeCategories.get(preview.categoryId()),
                        preview.productIds().stream().map(views::get).filter(Objects::nonNull).toList()))
                .filter(department -> !department.products().isEmpty()).toList();
        return new StorefrontDiscoveryView(
                arrivalIds.stream().map(views::get).filter(Objects::nonNull).toList(),
                promoted.stream().map(sale -> views.get(sale.productId())).filter(Objects::nonNull).toList(),
                departments);
    }

    /** 店面筛选用的分类。 */
    @Transactional(readOnly = true)
    public List<ProductCategory> categories() {
        MallAvailabilityGuard.requireEnabled(runtimeSettings);
        return categories.findActive();
    }

    /** 联想词条数。够填满下拉面板，又不至于让一次输入拖出一屏候选。 */
    public static final int SUGGESTION_LIMIT = 8;

    /**
     * 商城商品搜索联想，复用店面可见性规则。
     */
    @Transactional(readOnly = true)
    public List<String> suggest(String keyword) {
        MallAvailabilityGuard.requireEnabled(runtimeSettings);
        return products.suggestListedTitles(keyword, SUGGESTION_LIMIT);
    }

    private static StorefrontProductView toView(Product product, Map<Long, MerchantSummary> sellers,
                                                Map<Long, ProductDiscount> sales) {
        ProductDiscount sale = sales.get(product.id());
        return new StorefrontProductView(ProductViews.of(product, sale), sellers.get(product.merchantId()), sale);
    }

    private static StorefrontProductCardView toCardView(ProductPersistencePort.ProductCard card,
                                                        Map<Long, MerchantSummary> sellers,
                                                        Map<Long, ProductDiscount> sales) {
        return new StorefrontProductCardView(card, sellers.get(card.merchantId()), sales.get(card.id()));
    }
}
