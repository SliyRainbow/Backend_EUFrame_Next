package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSalePolicy;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.application.port.out.CartStoragePort;
import com.eypasoft.euframe.commerce.order.domain.CartItem;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.product.application.FlashSaleService;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductStoragePort;
import com.eypasoft.euframe.commerce.product.domain.FlashSale;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 购物车编排。
 *
 * <p>购物车不锁价、不锁库存：列表每次现算可用性（商品还在不在售、规格还卖不卖、
 * 库存够不够），不可用原因直接告诉买家，而不是等结算时才炸。价格展示以商品当前
 * 状态为准——加购时记下价格等于对买家撒谎。</p>
 */
@Service
public class CartService {

    private final CartStoragePort carts;
    private final ProductStoragePort products;
    private final MerchantDirectory merchants;
    private final MerchantSalePolicy salePolicy;
    private final FlashSaleService flashSales;

    public CartService(CartStoragePort carts, ProductStoragePort products,
                       MerchantDirectory merchants, MerchantSalePolicy salePolicy, FlashSaleService flashSales) {
        this.carts = carts;
        this.products = products;
        this.merchants = merchants;
        this.salePolicy = salePolicy;
        this.flashSales = flashSales;
    }

    /** 我的购物车：每条联出商品/规格/商户的展示信息与可用性；单价是此刻的有效价（含限时折扣）。 */
    @Transactional(readOnly = true)
    public List<CartItemView> list(long buyerId) {
        List<CartItem> items = carts.findByUser(buyerId);
        // 一次取齐涉及的店铺名片，而不是每条查一次
        List<Product> resolved = items.stream()
                .map(item -> products.findBySkuId(item.skuId()).orElse(null))
                .toList();
        List<Long> merchantIds = resolved.stream().filter(java.util.Objects::nonNull)
                .map(Product::merchantId).distinct().toList();
        Map<Long, MerchantSummary> sellers = merchants.summariesOf(merchantIds);
        Map<Long, FlashSale> sales = flashSales.activeSalesOf(resolved.stream().filter(java.util.Objects::nonNull)
                .map(Product::id).distinct().toList());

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
        // 先单独校验这一次的数量：与已有数量相加之前拦住超大的值，加法就不会溢出
        OrderLine.requireValidQuantity(quantity);
        Product target = products.findBySkuId(skuId).orElseThrow(() ->
                new BusinessException(404, "commerce.cart.sku_not_found", "规格不存在"));
        salePolicy.requireCanSellTo(List.of(target.merchantId()), buyerId);
        CartItem item = carts.findByUserAndSku(buyerId, skuId)
                .map(existing -> existing.withQuantity(existing.quantity() + quantity))
                .orElseGet(() -> CartItem.create(buyerId, skuId, quantity));
        return toView(carts.save(item), target, merchants.summariesOf(List.of(target.merchantId())),
                flashSales.activeSalesOf(List.of(target.id())));
    }

    /** 改数量。条目必须是买家自己的——拿别人的条目改数量等于动别人的购物车。 */
    @Transactional
    public CartItemView changeQuantity(long buyerId, long itemId, int quantity) {
        OrderLine.requireValidQuantity(quantity);
        CartItem item = carts.findByUser(buyerId).stream()
                .filter(candidate -> candidate.id() == itemId)
                .findFirst()
                .orElseThrow(() -> new BusinessException(404, "commerce.cart.item_not_found", "购物车条目不存在"));
        CartItem saved = carts.save(item.withQuantity(quantity));
        Product product = products.findBySkuId(saved.skuId()).orElse(null);
        return toView(saved, product,
                product == null ? Map.of() : merchants.summariesOf(List.of(product.merchantId())),
                product == null ? Map.of() : flashSales.activeSalesOf(List.of(product.id())));
    }

    /** 删除多条。条目归属由存储端口的 (userId, ids) 双条件保证。 */
    @Transactional
    public void remove(long buyerId, List<Long> itemIds) {
        carts.deleteByIds(buyerId, itemIds);
    }

    private CartItemView toView(CartItem item, Product product, Map<Long, MerchantSummary> sellers,
                                Map<Long, FlashSale> sales) {
        if (product == null) {
            // 规格/商品已被删除（CASCADE 通常会带走条目，这里是防御）
            return CartItemView.unavailable(item, "商品已删除");
        }
        ProductSku sku = product.skus().stream()
                .filter(candidate -> candidate.id() == item.skuId())
                .findFirst()
                .orElse(null);
        if (sku == null) return CartItemView.unavailable(item, "规格已删除");
        String reason = null;
        if (!product.status().isPurchasable()) reason = "商品已下架";
        else if (!sku.isActive()) reason = "该规格已停售";
        else if (!sku.canFulfill(item.quantity())) reason = "库存不足";
        MerchantSummary seller = sellers.get(product.merchantId());
        SkuPricing pricing = FlashSaleService.effectivePricing(sku, sales.get(product.id()));
        return new CartItemView(item.id(), item.skuId(), product.id(), product.listing().title(),
                product.listing().coverUrl(), sku.displayName(), pricing.amount(),
                pricing.points(), item.quantity(), product.merchantId(),
                seller == null ? null : seller.displayName(), seller == null ? null : seller.avatarUrl(),
                reason == null, reason);
    }

    /**
     * 购物车条目的展示投影。
     *
     * @param merchantAvatarUrl  店铺头像（店铺自己设的，否则店主头像）；都没有时为 null
     * @param available          是否可直接结算
     * @param unavailableReason  不可用时的买家可读原因
     */
    public record CartItemView(long itemId, long skuId, Long productId, String productTitle,
                               String coverUrl, String skuName, BigDecimal priceAmount,
                               Long pricePoints, int quantity, Long merchantId, String merchantName,
                               String merchantAvatarUrl, boolean available, String unavailableReason) {
        static CartItemView unavailable(CartItem item, String reason) {
            return new CartItemView(item.id(), item.skuId(), null, null, null, null, null, null,
                    item.quantity(), null, null, null, false, reason);
        }
    }
}
