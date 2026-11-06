package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.order.application.port.out.CashPaymentPort;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderStoragePort;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.product.application.port.out.StockPort;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.Comparator;

/**
 * 订单生命周期编排：取消与超时回收。
 *
 * <p>取消只发生在待支付：钱还没动，取消 = 回补库存 + 关闭进行中的现金支付 + 状态翻转 + 留痕。
 * 已支付的订单不在这里取消——退款是另一条需要商户/平台参与的路径。</p>
 *
 * <h2>关单前先问现金通道</h2>
 * <p>买家可能刚在易支付付完款、异步通知还在路上。这时直接关单，钱收了、单却取消了，库存也放给了别人。
 * 所以有进行中的现金支付时，关单前先向通道查一次（{@link CashPaymentPort#confirmUnpaid}）：
 * 已付就按支付结清，不再取消；查不到就先不关。查单是网络请求，在事务外进行，
 * 取消本身另开事务、先锁订单行——与通道结算、钱包付款排队执行。</p>
 */
@Service
public class OrderLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(OrderLifecycleService.class);

    private final OrderStoragePort orders;
    private final StockPort stock;
    private final CashPaymentPort cashPayments;
    private final MerchantDirectory merchants;
    private final OrderNotifier notifier;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Autowired
    public OrderLifecycleService(OrderStoragePort orders, StockPort stock, CashPaymentPort cashPayments,
                                 MerchantDirectory merchants, OrderNotifier notifier,
                                 PlatformTransactionManager transactionManager) {
        this(orders, stock, cashPayments, merchants, notifier, new TransactionTemplate(transactionManager),
                Clock.systemUTC());
    }

    OrderLifecycleService(OrderStoragePort orders, StockPort stock, CashPaymentPort cashPayments,
                          MerchantDirectory merchants, OrderNotifier notifier, TransactionOperations transactions,
                          Clock clock) {
        this.orders = orders;
        this.stock = stock;
        this.cashPayments = cashPayments;
        this.merchants = merchants;
        this.notifier = notifier;
        this.transactions = transactions;
        this.clock = clock;
    }

    /**
     * 买家主动取消。不存在与无权访问都是 404（与支付同一约定）。
     *
     * <p>通道查不到时不取消（502，请买家稍后再试）：宁可晚一点关单，也不能在钱可能已经到账的时候关掉。</p>
     */
    public OrderView cancelByBuyer(long buyerId, long orderId) {
        ShopOrder order = orders.findById(orderId)
                .filter(candidate -> candidate.buyerUserId() == buyerId)
                .orElseThrow(() -> new BusinessException(404, "commerce.order.not_found", "订单不存在"));
        if (!order.isPendingPayment()) throw notCancellable();
        if (!cashPayments.confirmUnpaid(orderId)) {
            throw new BusinessException(409, "commerce.order.already_paid", "订单已经付款，不能取消");
        }
        return transactions.execute(status -> {
            ShopOrder locked = orders.findByIdForUpdate(orderId).orElseThrow();
            // 查单到锁单之间，通道通知或另一个请求可能已经把它付清或取消了
            if (!locked.isPendingPayment()) throw notCancellable();
            return cancel(locked, "买家主动取消", OrderActor.BUYER, buyerId);
        });
    }

    /**
     * 系统超时取消（由 {@link OrderTimeoutCancellationJob} 逐单调用），每单独立事务，一单失败不挡其它单。
     *
     * @param evenIfChannelUnknown 通道一直查不到、已经等得够久了：这时仍查不到就照样取消，
     *                             之后真到账的钱会被记成待退款。为 false 时查不到就抛出，留给下一轮
     */
    public void cancelOverdue(long orderId, boolean evenIfChannelUnknown) {
        try {
            // 通道已收款：订单已按支付结清，不再取消
            if (!cashPayments.confirmUnpaid(orderId)) return;
        } catch (BusinessException channelUnknown) {
            if (!evenIfChannelUnknown) throw channelUnknown;
            log.warn("order timeout cancel proceeds without channel confirmation orderId={}", orderId);
        }
        transactions.executeWithoutResult(status -> {
            ShopOrder locked = orders.findByIdForUpdate(orderId).orElse(null);
            if (locked == null || !locked.isPendingPayment()) return;
            cancel(locked, "超时未支付，系统自动取消", OrderActor.SYSTEM, null);
            notifier.timeoutCancelled(locked);
        });
    }

    /** 在已锁住订单行的事务里取消。 */
    private OrderView cancel(ShopOrder order, String reason, OrderActor actor, Long actorId) {
        OrderStatus from = order.status();
        order.cancel(reason, clock.instant());
        // 与结算和退款统一 SKU 锁顺序；旧订单的展示顺序可能不同，已删除规格无需回补。
        for (OrderLine line : order.lines().stream().filter(item -> item.skuId() != null)
                .sorted(Comparator.comparingLong(OrderLine::skuId)).toList()) {
            stock.restore(line.skuId(), line.quantity(), clock.instant());
        }
        ShopOrder saved = orders.save(order);
        orders.appendEvent(saved.id(), from, OrderStatus.CANCELLED, actor, actorId, reason);
        cashPayments.closeOpenPayments(saved.id());
        return OrderViews.of(saved, merchants.summaryOf(saved.merchantId()).orElse(null));
    }

    private static BusinessException notCancellable() {
        return new BusinessException(409, "commerce.order.invalid_transition", "当前状态的订单不能取消");
    }
}
