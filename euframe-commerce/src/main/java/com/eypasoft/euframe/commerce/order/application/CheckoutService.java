package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSalePolicy;
import com.eypasoft.euframe.commerce.merchant.application.MerchantShippingService;
import com.eypasoft.euframe.commerce.merchant.application.SpendDiscountService;
import com.eypasoft.euframe.commerce.merchant.domain.ShippingCharge;
import com.eypasoft.euframe.commerce.merchant.domain.ShippingPolicy;
import com.eypasoft.euframe.commerce.merchant.domain.SpendDiscount;
import com.eypasoft.euframe.commerce.order.application.port.out.CartStoragePort;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderStoragePort;
import com.eypasoft.euframe.commerce.order.application.port.out.ShippingAddressStoragePort;
import com.eypasoft.euframe.commerce.order.domain.CartItem;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.OrderCharges;
import com.eypasoft.euframe.commerce.order.domain.OrderGoods;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderShipment;
import com.eypasoft.euframe.commerce.order.domain.ShippingAddress;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.product.application.FlashSaleService;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductStoragePort;
import com.eypasoft.euframe.commerce.product.application.port.out.StockPort;
import com.eypasoft.euframe.commerce.product.domain.FlashSale;
import com.eypasoft.euframe.commerce.product.domain.Product;
import com.eypasoft.euframe.commerce.product.domain.ProductSku;
import com.eypasoft.euframe.commerce.product.domain.SkuPricing;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 结算编排：把购物车/直购条目变成一组订单。
 *
 * <p><strong>跨商户拆单同生共死</strong>：整个 checkout 是一个事务。
 * 买家视角这是一次结算——商户 A 的订单成了、商户 B 的因库存不足没成，
 * 买家看到的就是「付了半单」。宁可整单失败让买家重试，也不留半成功的购物车状态。</p>
 *
 * <p>库存扣减用原子 UPDATE（{@link StockPort}），不走商品聚合 save——
 * 聚合的「读出-改-写回」在并发下会丢失更新，不超卖必须由数据库原子操作保证。</p>
 *
 * <p>金额全部由服务端按库里的现价算：请求里只有规格与数量，没有任何价格字段可以伪造。
 * 单价按此刻生效的限时折扣算，满减与运费按各店的设置算（{@link #price}），结算报价（{@link #quote}）走同一段——
 * 报给买家的就是下单时收的。</p>
 *
 * <p>幂等：先查 (buyer, idempotencyKey) 回放这一次结算建出的整批订单（跨商户拆单时不止一张）。
 * 两个相同的请求并发时，后到的那个撞 uk_shop_order_idempotency 整笔回滚，由全局异常处理器落 409——
 * 不在原地回放：PostgreSQL 在同一事务里撞了约束之后拒绝再执行任何语句，回放查询本身就会失败。
 * 买家带着同一个键再试一次，走到开头的回放分支，拿到的就是先到那个请求建好的单。</p>
 */
@Service
public class CheckoutService {

    private static final int ORDER_NO_MAX_ATTEMPTS = 3;

    /**
     * 一次结算最多几种规格。挡住一次塞进成千上万行的请求（每行都要查商品、扣库存、抢行锁），
     * 也让订单总额的算术有界：单价上限 × {@link OrderLine#MAX_QUANTITY} × 这个数仍远小于 long 的容量。
     */
    public static final int MAX_LINES_PER_CHECKOUT = 50;

    private final CartStoragePort carts;
    private final OrderStoragePort orders;
    private final ProductStoragePort products;
    private final StockPort stock;
    private final MerchantDirectory merchants;
    private final MerchantSalePolicy salePolicy;
    private final MerchantShippingService shipping;
    private final SpendDiscountService spendDiscounts;
    private final FlashSaleService flashSales;
    private final ShippingAddressStoragePort addresses;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Clock clock;

    @Autowired
    public CheckoutService(CartStoragePort carts, OrderStoragePort orders, ProductStoragePort products,
                           StockPort stock, MerchantDirectory merchants, MerchantSalePolicy salePolicy,
                           MerchantShippingService shipping, SpendDiscountService spendDiscounts,
                           FlashSaleService flashSales, ShippingAddressStoragePort addresses,
                           RuntimeSettingsProvider runtimeSettings) {
        this(carts, orders, products, stock, merchants, salePolicy, shipping, spendDiscounts, flashSales, addresses,
                runtimeSettings, Clock.systemUTC());
    }

    CheckoutService(CartStoragePort carts, OrderStoragePort orders, ProductStoragePort products,
                    StockPort stock, MerchantDirectory merchants, MerchantSalePolicy salePolicy,
                    MerchantShippingService shipping, SpendDiscountService spendDiscounts, FlashSaleService flashSales,
                    ShippingAddressStoragePort addresses, RuntimeSettingsProvider runtimeSettings, Clock clock) {
        this.carts = carts;
        this.orders = orders;
        this.products = products;
        this.stock = stock;
        this.merchants = merchants;
        this.salePolicy = salePolicy;
        this.shipping = shipping;
        this.spendDiscounts = spendDiscounts;
        this.flashSales = flashSales;
        this.addresses = addresses;
        this.runtimeSettings = runtimeSettings;
        this.clock = clock;
    }

    /**
     * 结算。{@code items} 与 {@code cartItemIds} 二选一，都空是 400。
     *
     * <p>{@code addressId} 为空则取买家的默认地址；跨商户拆出的每张单都送往同一个地址。</p>
     *
     * <p>{@code confirmedTotals} 是买家在结算弹窗里看到并确认的每张单合计（来自 {@link #quote}）。下单时重新定价，
     * 对不上就 409、什么都不动：看到报价之后限时折扣恰好结束、店主改了价或运费，不能按新价直接扣款——
     * 余额与积分支付是当场扣的。为空表示调用方没走报价，不核对。</p>
     *
     * @return 本商户分组后的全部订单（一单失败整组回滚）
     */
    @Transactional
    public List<OrderView> checkout(long buyerId, List<Item> items, List<Long> cartItemIds,
                                    Long addressId, String idempotencyKey, List<ConfirmedTotal> confirmedTotals) {
        requireMallEnabled();
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            // 幂等回放：带着同一个键重试，返回已建的那一整批单而不是再建一批
            List<ShopOrder> existing = orders.findByBuyerAndIdempotencyKey(buyerId, idempotencyKey.strip());
            if (!existing.isEmpty()) return existing.stream().map(this::toView).toList();
        }

        // 1) 解析条目来源，载入商品与规格
        List<ResolvedItem> resolved = resolve(buyerId, items, cartItemIds);
        if (resolved.isEmpty()) {
            throw new BusinessException(400, "commerce.order.empty", "结算内容不能为空");
        }

        // 2) 校验：商品在售、规格在售、库存够；店铺在营业、买家不是店主
        requireCanBuy(buyerId, resolved);

        // 3) 收货信息，要在扣库存之前解析完。
        //    先做完全部纯校验再动数据——地址填错时事务当然会回滚，但那要先白扣一轮库存、
        //    在热门规格上白拿一轮行锁，没有理由把一次必然失败的请求推到那么后面。
        Consignee consignee = resolveConsignee(buyerId, addressId);

        // 4) 定价，并与买家确认过的金额核对——同样要在扣库存之前
        Instant now = clock.instant();
        List<PricedOrder> priced = price(resolved, now);
        requireConfirmed(priced, confirmedTotals);

        // 5) 与取消/退款回补按相同 SKU 顺序加锁，避免反向购物车互相等待；报价及订单行顺序不变。
        for (ResolvedItem item : resolved.stream().sorted(Comparator.comparingLong(line -> line.sku().id())).toList()) {
            if (!stock.deduct(item.sku().id(), item.quantity(), now)) {
                throw new BusinessException(409, "commerce.order.stock_insufficient",
                        "「" + item.product().listing().title() + "」库存不足");
            }
        }

        // 6) 按商户分组拆单，每张单带上按店铺设置算好的满减与运费
        List<OrderView> created = new ArrayList<>();
        for (PricedOrder group : priced) {
            // 这一批订单共用同一个幂等键：它标识的是这次结算，不是某一张单
            ShopOrder order = ShopOrder.create(generateOrderNo(), buyerId, group.merchantId(),
                    group.lines(), idempotencyKey, now, OrderShipment.of(consignee), group.charges());
            ShopOrder saved = orders.save(order);
            orders.appendEvent(saved.id(), null, OrderStatus.PENDING_PAYMENT,
                    OrderActor.BUYER, buyerId, null);
            created.add(toView(saved));
        }

        // 7) 购物车来源：成功后清掉已下单的条目
        if (cartItemIds != null && !cartItemIds.isEmpty()) {
            carts.deleteByIds(buyerId, cartItemIds);
        }
        return created;
    }

    /**
     * 结算报价：这次结算会拆成哪几张单，每张的商品金额、运费、合计，以及能用什么付。
     *
     * <p>与 {@link #checkout} 同样的条目解析、同样的校验（在售、库存、店铺能卖给这位买家）、同一段定价，
     * 只是不扣库存、不建单——结算弹窗展示的金额从这里来，前端不另算运费。</p>
     */
    @Transactional(readOnly = true)
    public List<OrderQuote> quote(long buyerId, List<Item> items, List<Long> cartItemIds) {
        requireMallEnabled();
        List<ResolvedItem> resolved = resolve(buyerId, items, cartItemIds);
        if (resolved.isEmpty()) {
            throw new BusinessException(400, "commerce.order.empty", "结算内容不能为空");
        }
        requireCanBuy(buyerId, resolved);
        return price(resolved, clock.instant()).stream().map(PricedOrder::toQuote).toList();
    }

    /** 每张单的应付都与买家确认过的一致：张数相同、按店一一对上、现金与积分都相等。 */
    private static void requireConfirmed(List<PricedOrder> priced, List<ConfirmedTotal> confirmedTotals) {
        if (confirmedTotals == null) return;
        Map<Long, ConfirmedTotal> byMerchant = new HashMap<>();
        for (ConfirmedTotal total : confirmedTotals) byMerchant.putIfAbsent(total.merchantId(), total);
        boolean unchanged = confirmedTotals.size() == priced.size() && priced.stream().allMatch(group -> {
            ConfirmedTotal seen = byMerchant.get(group.merchantId());
            return seen != null && seen.totalAmount().compareTo(group.totalAmount()) == 0
                    && seen.totalPoints() == group.totalPoints();
        });
        if (!unchanged) {
            throw new BusinessException(409, "commerce.order.price_changed", "价格有变动，请确认新的金额后再提交");
        }
    }

    /** 商品在售、规格在售、库存够；店铺在营业、买家不是店主。 */
    private void requireCanBuy(long buyerId, List<ResolvedItem> resolved) {
        for (ResolvedItem item : resolved) {
            requireSellable(item);
        }
        salePolicy.requireCanSellTo(
                resolved.stream().map(item -> item.product().merchantId()).distinct().toList(), buyerId);
    }

    /**
     * 定价，下单与报价都走这里：单价按此刻生效的限时折扣算（行快照的就是折后单价），按商户分组（一组就是一张单），
     * 再按各店的设置算满减（只减现金）与运费（包邮门槛按减过之后的商品金额判断）。
     */
    private List<PricedOrder> price(List<ResolvedItem> resolved, Instant now) {
        Map<Long, FlashSale> sales = flashSales.activeSalesOf(
                resolved.stream().map(item -> item.product().id()).distinct().toList());
        Map<Long, List<OrderLine>> byMerchant = new LinkedHashMap<>();
        for (ResolvedItem item : resolved) {
            byMerchant.computeIfAbsent(item.product().merchantId(), k -> new ArrayList<>())
                    .add(item.toLine(sales.get(item.product().id())));
        }
        Map<Long, ShippingPolicy> policies = shipping.policiesOf(byMerchant.keySet());
        Map<Long, SpendDiscount> discounts = spendDiscounts.discountsOf(byMerchant.keySet());
        List<PricedOrder> priced = new ArrayList<>();
        byMerchant.forEach((merchantId, lines) -> priced.add(PricedOrder.of(merchantId, lines,
                policies.get(merchantId), discounts.get(merchantId), now)));
        return priced;
    }

    /**
     * 解析直购条目或购物车条目为「商品 + 规格 + 数量」的已校验形态。
     *
     * <p>同一规格只成一行：直购里重复出现的规格合并数量后再按上限校验（拆成两行各买 999 件，
     * 就绕过了单规格的购买上限）；重复的购物车条目 id 只算一次（同一条目算两次就是扣两次库存）。</p>
     */
    private List<ResolvedItem> resolve(long buyerId, List<Item> items, List<Long> cartItemIds) {
        Map<Long, Integer> quantityBySku = new LinkedHashMap<>();
        if (items != null && !items.isEmpty()) {
            requireWithinLineLimit(items.size());
            for (Item item : items) {
                OrderLine.requireValidQuantity(item.quantity());
                quantityBySku.merge(item.skuId(), item.quantity(), Integer::sum);
            }
        } else if (cartItemIds != null && !cartItemIds.isEmpty()) {
            requireWithinLineLimit(cartItemIds.size());
            // 购物车条目归属必须与买家一致：拿别人的条目结算等于替别人下单
            Map<Long, CartItem> mine = new LinkedHashMap<>();
            for (CartItem cartItem : carts.findByUser(buyerId)) mine.put(cartItem.id(), cartItem);
            for (Long cartItemId : new LinkedHashSet<>(cartItemIds)) {
                CartItem cartItem = mine.get(cartItemId);
                if (cartItem == null) {
                    throw new BusinessException(404, "commerce.cart.item_not_found", "购物车条目不存在");
                }
                // (user, sku) 在购物车里唯一，这里不会合并出第二份
                quantityBySku.merge(cartItem.skuId(), cartItem.quantity(), Integer::sum);
            }
        }
        List<ResolvedItem> resolved = new ArrayList<>();
        quantityBySku.forEach((skuId, quantity) -> resolved.add(resolveItem(skuId, quantity)));
        return resolved;
    }

    private static void requireWithinLineLimit(int count) {
        if (count > MAX_LINES_PER_CHECKOUT) {
            throw new BusinessException(400, "commerce.order.too_many_lines",
                    "一次最多结算 " + MAX_LINES_PER_CHECKOUT + " 种商品");
        }
    }

    private ResolvedItem resolveItem(long skuId, int quantity) {
        OrderLine.requireValidQuantity(quantity);
        // 规格的归属商品要现查：SKU 自己不知道自己属于谁
        Product product = products.findBySkuId(skuId).orElseThrow(() ->
                new BusinessException(404, "commerce.order.sku_not_found", "规格不存在"));
        ProductSku sku = product.skus().stream()
                .filter(candidate -> candidate.id() == skuId)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("sku not in its product: " + skuId));
        return new ResolvedItem(product, sku, quantity);
    }

    private void requireSellable(ResolvedItem item) {
        if (!item.product().status().isPurchasable()) {
            throw new BusinessException(409, "commerce.order.product_not_listed",
                    "「" + item.product().listing().title() + "」已不在售");
        }
        if (!item.sku().isActive()) {
            throw new BusinessException(409, "commerce.order.sku_inactive",
                    "「" + item.product().listing().title() + "」的该规格已停售");
        }
        if (!item.sku().canFulfill(item.quantity())) {
            throw new BusinessException(409, "commerce.order.stock_insufficient",
                    "「" + item.product().listing().title() + "」库存不足");
        }
    }

    /**
     * 取本次结算要用的收货信息。
     *
     * <p>不传地址就用默认地址——买家在结算页什么都不改也该能下单。
     * 拿别人的地址 id 下单与地址不存在同样是 404：区分开就等于确认
     * 「这个 id 存在，只是不属于你」，可以用来枚举他人的收货信息。</p>
     */
    private Consignee resolveConsignee(long buyerId, Long addressId) {
        if (addressId == null) {
            return addresses.findDefaultOf(buyerId)
                    .map(ShippingAddress::consignee)
                    .orElseThrow(() -> new BusinessException(400, "commerce.order.address_required",
                            "下单需要收货地址"));
        }
        return addresses.findById(addressId)
                .filter(address -> address.userId() == buyerId)
                .map(ShippingAddress::consignee)
                .orElseThrow(() -> new BusinessException(404, "commerce.address.not_found", "收货地址不存在"));
    }

    private void requireMallEnabled() {
        if (!runtimeSettings.mallEnabled()) {
            throw new BusinessException(403, "commerce.mall_disabled", "商城暂未开放");
        }
    }

    /** 单号：时间戳 + 随机段。撞 uk_shop_order_no 时重试，三次仍撞说明是程序缺陷。 */
    private String generateOrderNo() {
        for (int attempt = 0; ; attempt++) {
            String candidate = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").format(
                    java.time.LocalDateTime.now(java.time.ZoneOffset.UTC))
                    + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
            if (attempt >= ORDER_NO_MAX_ATTEMPTS - 1 || !orderNoExists(candidate)) return candidate;
        }
    }

    private boolean orderNoExists(String orderNo) {
        return orders.findByOrderNo(orderNo).isPresent();
    }

    private OrderView toView(ShopOrder order) {
        return OrderViews.of(order, merchants.summaryOf(order.merchantId()).orElse(null));
    }

    /** 一条结算请求项：直购用。 */
    public record Item(long skuId, int quantity) { }

    /**
     * 一张单的报价。现金金额是两位小数的元。不能用现金付的单（含只收积分的行）现金数字没有意义、为 0，积分同理。
     *
     * @param goodsAmount            商品现金小计（不含运费）
     * @param freeShippingOverAmount 这家店现金满多少包邮；不包邮为 null（给「再买多少包邮」的提示用）
     * @param freeShippingOverPoints 这家店积分满多少包邮；不包邮为 null
     * @param lines                  每行此刻的成交单价——下单时快照的就是它。结算弹窗按它显示行价，
     *                               而不是页面早先拿到的价（限时折扣可能刚好开始或结束、店主可能刚改了价）
     */
    public record OrderQuote(long merchantId, boolean cashPayable, boolean pointsPayable, BigDecimal goodsAmount,
                             long goodsPoints, BigDecimal discountAmount, BigDecimal shippingAmount,
                             long shippingPoints, BigDecimal totalAmount, long totalPoints,
                             BigDecimal freeShippingOverAmount, Long freeShippingOverPoints, List<QuoteLine> lines) { }

    /** 报价里的一行：规格与此刻的成交单价（现金或积分为 null 表示这一行不收那种）。 */
    public record QuoteLine(long skuId, BigDecimal unitPriceAmount, Long unitPricePoints, int quantity) { }

    /** 买家确认过的一张单的合计：报价里的 totalAmount 与 totalPoints。 */
    public record ConfirmedTotal(long merchantId, BigDecimal totalAmount, long totalPoints) { }

    /** 定好价的一组：一张单的行（已按限时折扣定价）、商品小计、这家店的运费设置，与算出的满减和运费。 */
    private record PricedOrder(long merchantId, List<OrderLine> lines, OrderGoods goods, ShippingPolicy policy,
                               OrderCharges charges) {
        static PricedOrder of(long merchantId, List<OrderLine> lines, ShippingPolicy policy, SpendDiscount discount,
                              Instant now) {
            OrderGoods goods = OrderGoods.of(lines);
            // 满减只减现金：这张单收得了现金才减
            BigDecimal off = goods.cashPayable() && discount != null
                    ? discount.discountFor(goods.amount(), now) : BigDecimal.ZERO;
            ShippingCharge shipping = policy.chargeFor(goods.amount().subtract(off), goods.points(),
                    goods.cashPayable(), goods.pointsPayable());
            return new PricedOrder(merchantId, lines, goods, policy, OrderCharges.of(shipping, off));
        }

        BigDecimal totalAmount() {
            return goods.payableAmount(charges);
        }

        long totalPoints() {
            return goods.payablePoints(charges);
        }

        OrderQuote toQuote() {
            return new OrderQuote(merchantId, goods.cashPayable(), goods.pointsPayable(), goods.amount(),
                    goods.points(), charges.discountAmount(), charges.shippingAmount(), charges.shippingPoints(),
                    totalAmount(), totalPoints(), policy.freeOverAmount(),
                    policy.freeOverPoints(), lines.stream().map(line -> new QuoteLine(line.skuId(),
                            line.unitPriceAmount(), line.unitPricePoints(), line.quantity())).toList());
        }
    }

    private record ResolvedItem(Product product, ProductSku sku, int quantity) {
        /** 行快照的是此刻的有效单价：有生效的限时折扣就是折后价。 */
        OrderLine toLine(FlashSale activeSale) {
            SkuPricing pricing = FlashSaleService.effectivePricing(sku, activeSale);
            return OrderLine.of(product.id(), sku.id(), product.listing().title(), sku.displayName(),
                    pricing.amount(), pricing.points(), quantity);
        }
    }
}
