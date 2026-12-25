package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.AfterSaleWorkflow.Advanced;
import com.eypasoft.euframe.commerce.aftersale.application.AfterSaleWorkflow.Step;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleDetail;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.domain.AfterSaleType;
import com.eypasoft.euframe.commerce.order.application.OrderNotifier;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;

/**
 * 买家的售后：申请、撤回、申请平台介入、寄回退货，以及查看。
 *
 * <p>不存在与不是自己的都是 404（与买家侧订单同一约定）。改售后单的动作走 {@link AfterSaleWorkflow}，
 * 它在事务提交之后才调通道退款，所以这些方法本身不开事务。</p>
 */
@Service
public class BuyerAfterSaleService {

    /** 一张订单至多申请这么多次售后（撤回的、被拒后关闭的都算）：反复申请再撤回，等于反复打扰店主。 */
    static final int MAX_REQUESTS_PER_ORDER = 3;

    private final AfterSalePersistencePort afterSales;
    private final OrderPersistencePort orders;
    private final AfterSaleWorkflow workflow;
    private final AfterSaleViewAssembler views;
    private final OrderNotifier notifier;
    private final Clock clock;

    @Autowired
    BuyerAfterSaleService(AfterSalePersistencePort afterSales, OrderPersistencePort orders, AfterSaleWorkflow workflow,
                          AfterSaleViewAssembler views, OrderNotifier notifier) {
        this(afterSales, orders, workflow, views, notifier, Clock.systemUTC());
    }

    BuyerAfterSaleService(AfterSalePersistencePort afterSales, OrderPersistencePort orders, AfterSaleWorkflow workflow,
                          AfterSaleViewAssembler views, OrderNotifier notifier, Clock clock) {
        this.afterSales = afterSales;
        this.orders = orders;
        this.workflow = workflow;
        this.views = views;
        this.notifier = notifier;
        this.clock = clock;
    }

    /**
     * 申请售后。先锁订单：与发货、另一次申请排队——不会一边刚申请仅退款、一边已经发了货，
     * 也不会同时开出两张售后单（{@code uk_after_sale_order_open} 是兜底）。
     */
    @Transactional
    public AfterSaleView request(long buyerId, long orderId, AfterSaleType type, String reason) {
        ShopOrder order = orders.findByIdForUpdate(orderId)
                .filter(candidate -> candidate.buyerUserId() == buyerId)
                .orElseThrow(() -> new BusinessException(404, "commerce.order.not_found", "订单不存在"));
        if (order.settledAt() != null) {
            // 结算在售后期限过后才进行，正常走不到这里；各实例时钟有偏差时这是最后一道闸
            throw new BusinessException(409, "commerce.after_sale.window_passed", "已超过售后期限");
        }
        List<AfterSale> earlier = afterSales.findByOrder(orderId);
        if (earlier.stream().anyMatch(AfterSale::isOpen)) {
            throw new BusinessException(409, "commerce.after_sale.already_open", "这张订单已有进行中的售后");
        }
        if (earlier.size() >= MAX_REQUESTS_PER_ORDER) {
            throw new BusinessException(409, "commerce.after_sale.too_many",
                    "这张订单申请售后的次数已达上限，请联系平台客服");
        }
        AfterSale requested = AfterSale.request(orderId, order.status(),
                order.shipment() == null ? null : order.shipment().confirmedAt(), type, reason, clock.instant());
        boolean merchantClosed = workflow.isMerchantClosed(order);
        if (merchantClosed) {
            requested.escalateForClosedMerchant();
        }
        AfterSale sale = afterSales.save(requested);
        afterSales.appendEvent(sale.id(), null, sale.status(), OrderActor.BUYER, buyerId,
                merchantClosed ? "所属店铺已关停，自动转交平台介入处理" : null);
        if (!merchantClosed) {
            notifier.afterSaleRequested(order, sale.id());
        }
        return views.view(sale, order);
    }

    /** 撤回。退款开始了、或已经把货寄出去了，就撤不回了。 */
    public AfterSaleView withdraw(long buyerId, long afterSaleId) {
        return advance(buyerId, afterSaleId, (sale, order, now) -> {
            sale.withdraw(now);
            return null;
        });
    }

    /** 不同意店主的拒绝，申请平台介入。 */
    public AfterSaleView escalate(long buyerId, long afterSaleId) {
        return advance(buyerId, afterSaleId, (sale, order, now) -> {
            sale.escalate(now);
            return null;
        });
    }

    /** 寄回退货：登记承运商与运单号，等店主确认收到。 */
    public AfterSaleView shipReturn(long buyerId, long afterSaleId, String carrier, String trackingNo) {
        return advance(buyerId, afterSaleId, (sale, order, now) -> {
            sale.shipReturn(carrier, trackingNo, now);
            return sale.returnCarrier() + " " + sale.returnTrackingNo();
        });
    }

    /** 我的售后，新的在前。 */
    @Transactional(readOnly = true)
    public PageResult<AfterSaleView> listMine(long buyerId, PageWindow window) {
        return views.page(afterSales.findByBuyer(buyerId, window));
    }

    @Transactional(readOnly = true)
    public AfterSaleDetail get(long buyerId, long afterSaleId) {
        AfterSale sale = afterSales.findById(afterSaleId).orElseThrow(AfterSaleWorkflow::notFound);
        ShopOrder order = orders.findById(sale.orderId())
                .filter(candidate -> candidate.buyerUserId() == buyerId)
                .orElseThrow(AfterSaleWorkflow::notFound);
        return views.detail(sale, order);
    }

    /** 我的某张订单的售后，新的在前。订单详情页据此显示售后进度。 */
    @Transactional(readOnly = true)
    public List<AfterSaleView> ofOrder(long buyerId, long orderId) {
        orders.findById(orderId)
                .filter(candidate -> candidate.buyerUserId() == buyerId)
                .orElseThrow(() -> new BusinessException(404, "commerce.order.not_found", "订单不存在"));
        return views.views(afterSales.findByOrder(orderId));
    }

    private AfterSaleView advance(long buyerId, long afterSaleId, Step step) {
        Advanced done = workflow.advance(afterSaleId, order -> order.buyerUserId() == buyerId, OrderActor.BUYER,
                buyerId, step);
        return views.view(done.afterSale(), done.order());
    }
}
