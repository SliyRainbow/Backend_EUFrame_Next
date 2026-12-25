package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.order.application.port.out.AfterSalePort;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

/**
 * 订单的履约：商户发货、买家确认收货。
 *
 * <p>状态迁移本身在 {@link ShopOrder} 聚合里，这里只做编排——鉴权、留痕、取展示名。
 * 与 {@link OrderLifecycleService}（取消与超时回收）分开：那条路径回补库存、
 * 这条路径不动库存，混在一起就要在每个方法里重新判断「现在该不该退库存」。</p>
 */
@Service
public class OrderShippingService {

    private final OrderPersistencePort orders;
    private final MerchantDirectory merchants;
    private final MerchantWorkspaceService workspace;
    private final AfterSalePort afterSales;
    private final OrderNotifier notifier;
    private final Clock clock;

    @Autowired
    public OrderShippingService(OrderPersistencePort orders, MerchantDirectory merchants,
                                MerchantWorkspaceService workspace, AfterSalePort afterSales,
                                OrderNotifier notifier) {
        this(orders, merchants, workspace, afterSales, notifier, Clock.systemUTC());
    }

    OrderShippingService(OrderPersistencePort orders, MerchantDirectory merchants, MerchantWorkspaceService workspace,
                         AfterSalePort afterSales, OrderNotifier notifier, Clock clock) {
        this.orders = orders;
        this.merchants = merchants;
        this.workspace = workspace;
        this.afterSales = afterSales;
        this.notifier = notifier;
        this.clock = clock;
    }

    /**
     * 商户发货。
     *
     * <p>被平台暂停的店仍要把已付款的单发出去（买家的钱已经付了），关闭的店不能。
     * 不是本店的订单是 404——403 等于确认「这张单存在，只是不归你」。</p>
     *
     * <p>买家申请了退款、还没处理完的单不能发（{@link AfterSalePort#blocksShipping}）：先锁订单再问，
     * 与申请售后排队。</p>
     */
    @Transactional
    public OrderView ship(long userId, long orderId, String carrier, String trackingNo, String note) {
        long merchantId = workspace.requireFulfillingMerchant(userId).id();
        ShopOrder order = orders.findByIdForUpdate(orderId)
                .filter(candidate -> candidate.merchantId() == merchantId)
                .orElseThrow(() -> new BusinessException(404, "commerce.order.not_found", "订单不存在"));
        if (afterSales.blocksShipping(orderId)) {
            throw new BusinessException(409, "commerce.order.after_sale_pending", "买家申请了退款，请先处理售后再发货");
        }

        OrderStatus from = order.status();
        order.ship(carrier, trackingNo, note, clock.instant());
        ShopOrder saved = orders.save(order);
        orders.appendEvent(saved.id(), from, OrderStatus.SHIPPED, OrderActor.MERCHANT, userId,
                carrier + " " + trackingNo);
        notifier.shipped(saved);
        return toView(saved);
    }

    /** 买家确认收货。不存在与无权访问都是 404（与买家侧其它用例同一约定）。 */
    @Transactional
    public OrderView confirmReceiptByBuyer(long buyerId, long orderId) {
        ShopOrder order = orders.findByIdForUpdate(orderId)
                .filter(candidate -> candidate.buyerUserId() == buyerId)
                .orElseThrow(() -> new BusinessException(404, "commerce.order.not_found", "订单不存在"));
        if (afterSales.blocksShipping(orderId)) {
            throw new BusinessException(409, "commerce.order.after_sale_pending", "该订单正在处理售后退款，请先处理或撤回售后再确认收货");
        }
        ShopOrder confirmed = confirm(order, OrderActor.BUYER, buyerId, "买家确认收货");
        notifier.receiptConfirmed(confirmed);
        return toView(confirmed);
    }

    /**
     * 超时自动确认（由 {@link OrderAutoConfirmReceiptJob} 逐单调用）。
     * 每单独立事务：一单失败不挡其它单。
     */
    @Transactional
    public void confirmReceiptBySystem(long orderId) {
        ShopOrder order = orders.findByIdForUpdate(orderId).orElse(null);
        // 买家已自行确认或存在未完结售后时跳过，不在争议期间自动放行结算
        if (order == null || order.status() != OrderStatus.SHIPPED || afterSales.hasOpenAfterSale(orderId)) return;
        notifier.receiptAutoConfirmed(confirm(order, OrderActor.SYSTEM, null, "超过确认期限，系统自动确认收货"));
    }

    private ShopOrder confirm(ShopOrder order, OrderActor actor, Long actorId, String note) {
        OrderStatus from = order.status();
        order.confirmReceipt(clock.instant());
        ShopOrder saved = orders.save(order);
        orders.appendEvent(saved.id(), from, OrderStatus.FULFILLED, actor, actorId, note);
        return saved;
    }

    private OrderView toView(ShopOrder order) {
        return OrderViews.of(order, merchants.summaryOf(order.merchantId()).orElse(null));
    }
}
