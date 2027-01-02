package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.common.MallAvailabilityGuard;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSalePolicy;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.application.port.out.CartPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.CartItem;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.product.application.ProductDiscountService;
import com.eypasoft.euframe.commerce.product.application.StorefrontReadExecutorConfig;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import com.eypasoft.euframe.commerce.product.application.port.out.PurchaseSku;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.common.concurrent.ParallelReads;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * 购物车用例编排。
 *
 * <p>加购不锁定价格或库存；读取时按商品当前状态计算价格、可用性和不可用原因。</p>
 */
@Service
public class CartService {

    private final CartPersistencePort carts;
    private final ProductPersistencePort products;
    private final MerchantDirectory merchants;
    private final MerchantSalePolicy salePolicy;
    private final ProductDiscountService discounts;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Executor readExecutor;

    public CartService(CartPersistencePort carts, ProductPersistencePort products,
                       MerchantDirectory merchants, MerchantSalePolicy salePolicy, ProductDiscountService discounts) {
        this(carts, products, merchants, salePolicy, discounts, RuntimeSettingsProvider.DEFAULTS, Runnable::run);
    }

    public CartService(CartPersistencePort carts, ProductPersistencePort products,
                       MerchantDirectory merchants, MerchantSalePolicy salePolicy,
                       ProductDiscountService discounts, RuntimeSettingsProvider runtimeSettings) {
        this(carts, products, merchants, salePolicy, discounts, runtimeSettings, Runnable::run);
    }

    @Autowired
    public CartService(CartPersistencePort carts, ProductPersistencePort products,
                       MerchantDirectory merchants, MerchantSalePolicy salePolicy,
                       ProductDiscountService discounts, RuntimeSettingsProvider runtimeSettings,
                       @Qualifier(StorefrontReadExecutorConfig.BEAN_NAME) Executor readExecutor) {
        this.carts = carts;
        this.products = products;
        this.merchants = merchants;
        this.salePolicy = salePolicy;
        this.discounts = discounts;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
        this.readExecutor = Objects.requireNonNull(readExecutor, "readExecutor");
    }

    /** 我的购物车：每条联出商品/规格/商户的展示信息与可用性；单价是此刻的有效价（含限时折扣）。 */
    public List<CartItemView> list(long buyerId) {
        MallAvailabilityGuard.requireEnabled(runtimeSettings);
        List<CartItem> items = carts.findByUser(buyerId);
        if (items.isEmpty()) {
            return List.of();
        }
        // 一次取齐涉及的店铺名片与有效折扣，并行执行而不是串行等待
        Map<Long, PurchaseSku> purchaseSkus = products.findPurchaseSkus(items.stream().map(CartItem::skuId).toList());
        List<PurchaseSku> resolved = items.stream()
                .map(item -> purchaseSkus.get(item.skuId()))
                .toList();
        List<Long> merchantIds = resolved.stream().filter(Objects::nonNull)
                .map(PurchaseSku::merchantId).distinct().toList();
        List<Long> productIds = resolved.stream().filter(Objects::nonNull)
                .map(PurchaseSku::productId).distinct().toList();
        Map<Long, MerchantSummary> sellers;
        Map<Long, ProductDiscount> sales;
        if (merchantIds.isEmpty() && productIds.isEmpty()) {
            sellers = Map.of();
            sales = Map.of();
        } else {
            var sellersFuture = ParallelReads.supply(() -> merchants.summariesOf(merchantIds), readExecutor);
            var salesFuture = ParallelReads.supply(() -> discounts.activeDiscountsOf(productIds), readExecutor);
            ParallelReads.awaitAll(sellersFuture, salesFuture);
            sellers = sellersFuture.join();
            sales = salesFuture.join();
        }

        List<CartItemView> views = new java.util.ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            views.add(toView(items.get(i), resolved.get(i), sellers, sales));
        }
        return views;
    }

    /**
     * 加购：同一规格已在购物车时数量合并（uk_cart_item_user_sku 兜底，应用层先合并），
     * 合并后同样不能超过单规格的购买上限。
     *
     * <p>规格必须真实存在；在不在售不拦——买家可以先放着，结算时再校验。
     * 但自家店的商品、停业店铺的商品当场就拒：它们结算时必然被拒，放进购物车只是白占一格。</p>
     */
    @Transactional
    public CartItemView add(long buyerId, long skuId, int quantity) {
        MallAvailabilityGuard.requireEnabled(runtimeSettings);
        // 先单独校验这一次的数量：与已有数量相加之前拦住超大的值，加法就不会溢出
        OrderLine.requireValidQuantity(quantity);
        PurchaseSku target = java.util.Optional.ofNullable(products.findPurchaseSkus(List.of(skuId)).get(skuId)).orElseThrow(() ->
                new BusinessException(404, "commerce.cart.sku_not_found", "规格不存在"));
        salePolicy.requireCanSellTo(List.of(target.merchantId()), buyerId);
        carts.lockForWrite(buyerId);
        CartItem item = carts.findByUserAndSku(buyerId, skuId)
                .map(existing -> existing.withQuantity(existing.quantity() + quantity))
                .orElseGet(() -> CartItem.create(buyerId, skuId, quantity));
        return toView(carts.save(item), target, merchants.summariesOf(List.of(target.merchantId())),
                discounts.activeDiscountsOf(List.of(target.productId())));
    }

    /** 改数量。条目必须是买家自己的——拿别人的条目改数量等于动别人的购物车。 */
    @Transactional
    public CartItemView changeQuantity(long buyerId, long itemId, int quantity) {
        MallAvailabilityGuard.requireEnabled(runtimeSettings);
        OrderLine.requireValidQuantity(quantity);
        carts.lockForWrite(buyerId);
        CartItem item = carts.findByUserAndIds(buyerId, List.of(itemId)).stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException(404, "commerce.cart.item_not_found", "购物车条目不存在"));
        CartItem saved = carts.save(item.withQuantity(quantity));
        PurchaseSku product = products.findPurchaseSkus(List.of(saved.skuId())).get(saved.skuId());
        return toView(saved, product,
                product == null ? Map.of() : merchants.summariesOf(List.of(product.merchantId())),
                product == null ? Map.of() : discounts.activeDiscountsOf(List.of(product.productId())));
    }

    /** 删除多条。条目归属由存储端口的 (userId, ids) 双条件保证。 */
    @Transactional
    public void remove(long buyerId, List<Long> itemIds) {
        MallAvailabilityGuard.requireEnabled(runtimeSettings);
        carts.lockForWrite(buyerId);
        carts.deleteByIds(buyerId, itemIds);
    }

    private CartItemView toView(CartItem item, PurchaseSku product, Map<Long, MerchantSummary> sellers,
                                Map<Long, ProductDiscount> sales) {
        if (product == null) {
            // 规格/商品已被删除（CASCADE 通常会带走条目，这里是防御）
            return CartItemView.unavailable(item, "商品已删除");
        }
        ProductSku sku = product.sku();
        MerchantSummary seller = sellers.get(product.merchantId());
        String reason = null;
        if (seller == null || !seller.active()) reason = "店铺暂停营业";
        else if (!product.status().isPurchasable()) reason = "商品已下架";
        else if (!sku.isActive()) reason = "该规格已停售";
        int maxQuantity = reason == null
                ? Math.min(OrderLine.MAX_QUANTITY, sku.stockQuantity() == null ? OrderLine.MAX_QUANTITY : sku.stockQuantity())
                : 0;
        if (reason == null && !sku.canFulfill(item.quantity())) reason = "库存不足";
        SkuPricing pricing = ProductDiscountService.effectivePricing(sku, sales.get(product.productId()));
        return new CartItemView(item.id(), item.skuId(), product.productId(), product.title(),
                product.coverUrl(), sku.displayName(), pricing.amount(),
                pricing.points(), item.quantity(), product.merchantId(),
                seller == null ? null : seller.displayName(), seller == null ? null : seller.avatarUrl(),
                reason == null, reason, maxQuantity);
    }

    /**
     * 购物车条目的展示投影。
     *
     * @param merchantAvatarUrl  店铺头像（店铺自己设的，否则店主头像）；都没有时为 null
     * @param available          是否可直接结算
     * @param unavailableReason  不可用时的买家可读原因
     * @param maxQuantity        当前可购买的最大数量，停业、停售或售罄时为零
     */
    public record CartItemView(long itemId, long skuId, Long productId, String productTitle,
                               String coverUrl, String skuName, BigDecimal priceAmount,
                               Long pricePoints, int quantity, Long merchantId, String merchantName,
                               String merchantAvatarUrl, boolean available, String unavailableReason, int maxQuantity) {
        static CartItemView unavailable(CartItem item, String reason) {
            return new CartItemView(item.id(), item.skuId(), null, null, null, null, null, null,
                    item.quantity(), null, null, null, false, reason, 0);
        }
    }
}
