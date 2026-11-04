package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductCategoryStoragePort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductStoragePort;
import com.eypasoft.euframe.commerce.product.domain.FlashSale;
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

/**
 * 店面的只读查询：买家看到的那一面。
 *
 * <p>这里<strong>只返回在售商品</strong>。草稿、待审、被驳回、已下架的商品对买家一律不存在——
 * 不是"看得到但点不了"，是查不到。把可见性判断留给展示层，迟早有一个入口忘了判。</p>
 *
 * <p>整个类没有写操作，也不接受任何身份参数：店面对游客开放，取到什么只取决于商品状态。</p>
 */
@Service
public class StorefrontService {

    private final ProductStoragePort products;
    private final ProductCategoryStoragePort categories;
    private final MerchantDirectory merchants;
    private final RuntimeSettingsProvider runtimeSettings;
    private final FlashSaleService flashSales;

    public StorefrontService(ProductStoragePort products,
                             ProductCategoryStoragePort categories,
                             MerchantDirectory merchants,
                             RuntimeSettingsProvider runtimeSettings,
                             FlashSaleService flashSales) {
        this.products = products;
        this.categories = categories;
        this.merchants = merchants;
        this.runtimeSettings = runtimeSettings;
        this.flashSales = flashSales;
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
    public PageResult<StorefrontProductView> list(Long categoryId, String keyword, StorefrontSort sort,
                                                  PageWindow window) {
        requireMallEnabled();
        PageResult<Product> page = products.findListed(expandCategory(categoryId), keyword, sort, window);
        // 一次取齐本页涉及的卖家名片，而不是每件商品查一次
        Map<Long, MerchantSummary> sellers = merchants.summariesOf(
                page.content().stream().map(Product::merchantId).distinct().toList());
        Map<Long, FlashSale> sales = flashSales.activeSalesOf(page.content().stream().map(Product::id).toList());
        return page.map(product -> toView(product, sellers, sales));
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
        return toView(product, merchants.summariesOf(List.of(product.merchantId())),
                flashSales.activeSalesOf(List.of(product.id())));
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
     * 顶栏搜索的商品联想。
     *
     * <p>与内容侧的 {@code /api/search/suggest} 是两个端点而不是一个：
     * 让搜索模块去认识商品，等于把商城的可见性规则（只有在售商品存在）
     * 复制到另一个模块里，两边迟早对不上。买家在商城里搜，就打商城的联想。</p>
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
                                                Map<Long, FlashSale> sales) {
        FlashSale sale = sales.get(product.id());
        return new StorefrontProductView(ProductViews.of(product, sale), sellers.get(product.merchantId()), sale);
    }
}
