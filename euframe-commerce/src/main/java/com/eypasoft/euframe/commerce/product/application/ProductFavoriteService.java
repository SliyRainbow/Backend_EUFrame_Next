package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductFavoritePersistencePort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 买家的商品收藏（心愿单）。
 *
 * <p>归属只从登录身份取，接口不接受 userId 入参——让调用方声明自己是谁，
 * 随后任何一处漏校验都是越权。</p>
 *
 * <p>「在售」是这里的唯一可见性口径：收藏一件已下架的商品没有意义，
 * 列表与计数也都只算还在售的。收藏记录本身不删——商品可能只是被商户临时下架，
 * 回来之后收藏应当还在。</p>
 */
@Service
public class ProductFavoriteService {

    private final ProductFavoritePersistencePort favorites;
    private final ProductPersistencePort products;
    private final MerchantDirectory merchants;
    private final RuntimeSettingsProvider runtimeSettings;
    private final ProductDiscountService discounts;

    public ProductFavoriteService(ProductFavoritePersistencePort favorites, ProductPersistencePort products,
                                  MerchantDirectory merchants, RuntimeSettingsProvider runtimeSettings,
                                  ProductDiscountService discounts) {
        this.favorites = favorites;
        this.products = products;
        this.merchants = merchants;
        this.runtimeSettings = runtimeSettings;
        this.discounts = discounts;
    }

    /**
     * 收藏一件商品。
     *
     * <p>重复收藏是成功而不是 409：用户连点两下心形是常见操作，报错只会让人困惑。
     * 返回收藏后的状态，前端据此渲染心形，不必自己猜。</p>
     */
    @Transactional
    public boolean add(long userId, long productId) {
        requireMallEnabled();
        requirePurchasable(productId);
        favorites.add(userId, productId);
        return true;
    }

    /** 取消收藏。原本就没收藏也是成功——与收藏对称，都以「最终状态」为准。 */
    @Transactional
    public boolean remove(long userId, long productId) {
        requireMallEnabled();
        favorites.remove(userId, productId);
        return false;
    }

    /** 我收藏了多少件（仍在售的）商品。供个人资料的收藏统计使用。 */
    @Transactional(readOnly = true)
    public long countMine(long userId) {
        return favorites.countByUser(userId);
    }

    /**
     * 我收藏的商品，新收藏的在前。
     *
     * <p>先取 id 分页、再批量取详情：两步各一次查询，比让收藏表去 join 商品与规格
     * 更好分页，也让「在售」这条过滤只写在一处。</p>
     */
    @Transactional(readOnly = true)
    public PageResult<StorefrontProductView> listMine(long userId, PageWindow window) {
        requireMallEnabled();
        PageResult<Long> ids = favorites.findProductIdsByUser(userId, window);
        if (ids.content().isEmpty()) {
            return PageResult.of(List.of(), window, ids.totalElements());
        }

        Map<Long, Product> byId = products.findListedByIds(ids.content()).stream()
                .collect(Collectors.toMap(Product::id, Function.identity()));
        Map<Long, MerchantSummary> sellers = merchants.summariesOf(
                byId.values().stream().map(Product::merchantId).distinct().toList());
        Map<Long, ProductDiscount> sales = discounts.activeDiscountsOf(byId.keySet());
        // 按收藏顺序还原（端口按 id 返回，不保证与入参同序）；
        // 查不到的直接略过而不是留一个 null——列表里混 null 会把判空推给每一个消费者。
        List<StorefrontProductView> views = ids.content().stream()
                .map(byId::get)
                .filter(Objects::nonNull)
                .map(product -> toView(product, sellers, sales))
                .toList();
        return PageResult.of(views, window, ids.totalElements());
    }

    /**
     * 这一批商品里我收藏了哪些。
     *
     * <p>店面列表与详情页用它渲染心形的初始状态；未登录时返回空集，
     * 调用方不必先判登录。</p>
     */
    @Transactional(readOnly = true)
    public Set<Long> filterFavorited(Long userId, List<Long> productIds) {
        if (userId == null || userId <= 0) return Set.of();
        return favorites.findFavoritedProductIds(userId, productIds);
    }

    private void requirePurchasable(long productId) {
        products.findById(productId)
                .filter(product -> product.status().isPurchasable())
                .orElseThrow(() -> new BusinessException(404, "commerce.product.not_found", "商品不存在"));
    }

    /** 商城总开关关闭时整个店面下线，收藏也一并停用（与 StorefrontService 同一条规则）。 */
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
}
