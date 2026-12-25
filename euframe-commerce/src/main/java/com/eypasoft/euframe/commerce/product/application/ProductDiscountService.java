package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductDiscountPersistencePort;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 商品折扣：店主管理活动，店面、购物车与下单共用当前有效价格。
 *
 * <p>「此刻卖多少钱」只有这一处（{@link #effectivePricing}）：店面显示的、购物车里的、结算报价与下单收的，
 * 都从这里来。店主改商品的视图不经这里，看到的是原价。</p>
 */
@Service
public class ProductDiscountService {

    private final ProductDiscountPersistencePort sales;
    private final ProductPersistencePort products;
    private final MerchantWorkspaceService workspace;
    private final Clock clock;

    @Autowired
    public ProductDiscountService(ProductDiscountPersistencePort sales, ProductPersistencePort products,
                            MerchantWorkspaceService workspace) {
        this(sales, products, workspace, Clock.systemUTC());
    }

    ProductDiscountService(ProductDiscountPersistencePort sales, ProductPersistencePort products, MerchantWorkspaceService workspace,
                     Clock clock) {
        this.sales = sales;
        this.products = products;
        this.workspace = workspace;
        this.clock = clock;
    }

    /** 店主读取自己商品的折扣，包括尚未开始或已经结束的活动。 */
    @Transactional(readOnly = true)
    public Optional<ProductDiscount> mine(long userId, long productId) {
        requireOwned(userId, productId, false);
        return sales.findByProduct(productId);
    }

    /**
     * 创建或整份替换。结束时间为空表示长期活动；指定结束时间时必须在将来。
     * 与改商品同一规则：暂停、关闭的店不能设。
     */
    @Transactional
    public ProductDiscount save(long userId, long productId, String name, BigDecimal rate, Instant startsAt, Instant endsAt) {
        requireOwned(userId, productId, true);
        ProductDiscount sale = new ProductDiscount(productId, name, rate, startsAt, endsAt);
        if (endsAt != null && !endsAt.isAfter(clock.instant())) {
            throw new BusinessException(400, "commerce.product_discount.already_over", "结束时间已经过去了");
        }
        return sales.save(sale);
    }

    /** 提前结束（或撤掉还没开始的）。 */
    @Transactional
    public void cancel(long userId, long productId) {
        requireOwned(userId, productId, true);
        sales.deleteByProduct(productId);
    }

    /** 一批商品此刻生效的折扣（按商品 id）。 */
    @Transactional(readOnly = true)
    public Map<Long, ProductDiscount> activeDiscountsOf(Collection<Long> productIds) {
        return sales.findActiveByProducts(productIds, clock.instant());
    }

    /** 读取有可购买规格的活动商品，按活动开始时间和商品 ID 稳定排序。 */
    @Transactional(readOnly = true)
    public List<ProductDiscount> promotedSales(int limit) {
        return sales.findPromoted(clock.instant(), limit);
    }

    /** 这条规格此刻的有效报价：有生效的折扣就打折（折前价成为划线价），否则原价。 */
    public static SkuPricing effectivePricing(ProductSku sku, ProductDiscount activeSale) {
        return activeSale == null ? sku.pricing() : activeSale.applyTo(sku.pricing());
    }

    private void requireOwned(long userId, long productId, boolean forEdit) {
        long merchantId = (forEdit ? workspace.requireActiveMerchant(userId) : workspace.requireMerchant(userId)).id();
        Product product = products.findById(productId).orElse(null);
        // 不存在与不是你的都是 404：返回 403 等于确认「这个 id 存在，只是不属于你」
        if (product == null || product.merchantId() != merchantId) {
            throw new BusinessException(404, "commerce.product.not_found", "商品不存在");
        }
    }
}
