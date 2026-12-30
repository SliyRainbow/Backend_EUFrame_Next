package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductCategoryPersistencePort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductCategory;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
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

    public StorefrontService(ProductPersistencePort products,
                             ProductCategoryPersistencePort categories,
                             MerchantDirectory merchants,
                             RuntimeSettingsProvider runtimeSettings,
                             ProductDiscountService discounts) {
        this.products = products;
        this.categories = categories;
        this.merchants = merchants;
        this.runtimeSettings = runtimeSettings;
        this.discounts = discounts;
    }

    /**
     * 店面列表。
     *
     * @param categoryId 为 null 时不限分类；传根分类时自动带上它启用中的子分类——
     *                   选中「饰品/挂件」必须能看到「徽章/吧唧」，否则根分类这个货架
     *                   就只剩直挂的商品，子分类下的全被藏起来了
     * @param keyword    为 null 时不搜；按标题/副标题模糊匹配
     */
    @Transactional(readOnly = true)
    public PageResult<StorefrontProductCardView> list(Long categoryId, String keyword, StorefrontSort sort,
                                                      PageWindow window) {
        return list(null, categoryId, keyword, sort, StorefrontFilter.NONE, window);
    }

    @Transactional(readOnly = true)
    public PageResult<StorefrontProductCardView> list(Long merchantId, Long categoryId, String keyword,
                                                      StorefrontSort sort, PageWindow window) {
        return list(merchantId, categoryId, keyword, sort, StorefrontFilter.NONE, window);
    }

    @Transactional(readOnly = true)
    public PageResult<StorefrontProductCardView> list(Long merchantId, Long categoryId, String keyword,
                                                      StorefrontSort sort, StorefrontFilter filter, PageWindow window) {
        requireMallEnabled();
        if (merchantId != null) merchants.requireActive(merchantId);
        StorefrontFilter effectiveFilter = filter == null ? StorefrontFilter.NONE : filter;
        PageResult<ProductPersistencePort.ProductCard> page =
                products.findListedCards(merchantId, expandCategory(categoryId), keyword, sort, effectiveFilter, window);
        // 一次取齐本页涉及的卖家名片，而不是每件商品查一次
        Map<Long, MerchantSummary> sellers = merchants.summariesOf(
                page.content().stream().map(ProductPersistencePort.ProductCard::merchantId).distinct().toList());
        Map<Long, ProductDiscount> sales = discounts.activeDiscountsOf(
                page.content().stream().map(ProductPersistencePort.ProductCard::id).toList());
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
    @Transactional(readOnly = true)
    public StorefrontProductView get(long productId) {
        requireMallEnabled();
        Product product = products.findById(productId)
                .filter(candidate -> candidate.status().isPurchasable())
                .orElseThrow(() -> new BusinessException(404, "commerce.product.not_found", "商品不存在"));
        var merchant = merchants.requireActive(product.merchantId());
        return toView(product, Map.of(merchant.id(), merchants.summaryOf(merchant)),
                discounts.activeDiscountsOf(List.of(product.id())));
    }

    /** 上新三件、活动三件、最多四个类目各两件；所有价格沿用商品详情的折扣规则。 */
    @Transactional(readOnly = true)
    public StorefrontDiscoveryView discovery() {
        requireMallEnabled();
        var arrivalIds = products.findAvailableLatestIds(3);
        var previews = products.findCategoryPreviews(4, 2);
        var promoted = discounts.promotedSales(3);
        var ids = Stream.of(
                        arrivalIds.stream(),
                        previews.stream().flatMap(preview -> preview.productIds().stream()),
                        promoted.stream().map(ProductDiscount::productId))
                .flatMap(s -> s)
                .distinct()
                .toList();
        var cards = products.findListedCardsByIds(ids);
        var sellers = merchants.summariesOf(cards.stream().map(ProductPersistencePort.ProductCard::merchantId).distinct().toList());
        var activeDiscounts = discounts.activeDiscountsOf(cards.stream().map(ProductPersistencePort.ProductCard::id).toList());
        var views = cards.stream().collect(Collectors.toMap(
                ProductPersistencePort.ProductCard::id,
                card -> toCardView(card, sellers, activeDiscounts)));
        var activeCategories = categories.findActive().stream().collect(Collectors.toMap(ProductCategory::id, category -> category));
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
        requireMallEnabled();
        return categories.findActive();
    }

    /** 联想词条数。够填满下拉面板，又不至于让一次输入拖出一屏候选。 */
    public static final int SUGGESTION_LIMIT = 8;

    /**
     * 商城商品搜索联想，复用店面可见性规则。
     */
    @Transactional(readOnly = true)
    public List<String> suggest(String keyword) {
        requireMallEnabled();
        return products.suggestListedTitles(keyword, SUGGESTION_LIMIT);
    }

    /**
     * 商城总开关。
     *
     * <p>{@code mall_policy.mallEnabled} 关闭时整个店面下线——前端的模块开关只是不显示入口，
     * 直接请求接口仍然要被挡住，否则"关掉商城"就只是把链接藏起来而已。</p>
     */
    private void requireMallEnabled() {
        if (!runtimeSettings.mallEnabled()) {
            throw new BusinessException(403, "commerce.mall_disabled", "商城暂未开放");
        }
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
