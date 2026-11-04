package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.order.application.port.out.CashPaymentPort;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderStoragePort;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.user.api.WalletPayment;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * 站内即时支付：用积分或余额付清订单。
 *
 * <p>扣款之前先在事务外问现金通道（{@link CashPaymentPort#confirmUnpaid}）：买家可能已经在易支付付了款、
 * 只是通知还没到，这时再扣积分或余额就是同一张单付了两次。通道说已付，就当场按现金支付结清，这次不扣。</p>
 *
 * <p>然后「扣款 → 标记已付 → 关闭进行中的现金支付链接」在同一个事务里，同生共死。
 * 事务先锁订单行：同一张单上的积分/余额付款、现金通道结算与取消在这里排队，
 * 后到的那个看到的已经是「已支付」或「已取消」。钱包扣款的幂等键是订单号，重试不会扣两次。
 * 关掉旧链接之后，买家若仍在旧的支付页付了款，那笔钱会被记成待退款，而不是再结算一次。</p>
 */
@Service
public class OrderPaymentService {

    private final OrderStoragePort orders;
    private final WalletPayment walletPayment;
    private final CashPaymentPort cashPayments;
    private final RuntimeSettingsProvider runtimeSettings;
    private final MerchantDirectory merchants;
    private final OrderNotifier notifier;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Autowired
    public OrderPaymentService(OrderStoragePort orders, WalletPayment walletPayment, CashPaymentPort cashPayments,
                               RuntimeSettingsProvider runtimeSettings, MerchantDirectory merchants,
                               OrderNotifier notifier, PlatformTransactionManager transactionManager) {
        this(orders, walletPayment, cashPayments, runtimeSettings, merchants, notifier,
                new TransactionTemplate(transactionManager), Clock.systemUTC());
    }

    OrderPaymentService(OrderStoragePort orders, WalletPayment walletPayment, CashPaymentPort cashPayments,
                        RuntimeSettingsProvider runtimeSettings, MerchantDirectory merchants,
                        OrderNotifier notifier, TransactionOperations transactions, Clock clock) {
        this.orders = orders;
        this.walletPayment = walletPayment;
        this.cashPayments = cashPayments;
        this.runtimeSettings = runtimeSettings;
        this.merchants = merchants;
        this.notifier = notifier;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** 积分支付。站点可以在 mall_policy 里关掉它；关掉只影响新支付。 */
    public OrderView payWithPoints(long buyerId, long orderId) {
        if (!runtimeSettings.allowPointsPayment()) {
            throw new BusinessException(403, "commerce.order.points_payment_disabled", "积分支付暂未开放");
        }
        return pay(buyerId, orderId, PaymentMethod.POINTS, order -> walletPayment.debitPoints(buyerId,
                order.totalPoints(), "ORDER_PAYMENT", order.orderNo(), "商城订单 " + order.orderNo()));
    }

    /** 余额支付。余额不足由钱包抛 400 wallet.balance_insufficient，直接透传给买家。 */
    public OrderView payWithBalance(long buyerId, long orderId) {
        return pay(buyerId, orderId, PaymentMethod.BALANCE, order -> walletPayment.debitBalance(buyerId,
                order.totalAmount(), "ORDER_PAYMENT", order.orderNo(), "商城订单 " + order.orderNo()));
    }

    /**
     * 先确认能付（不加锁，免得为一张不能付的单去问通道），再问现金通道，最后在锁住订单的事务里扣款结清。
     *
     * @throws BusinessException 409：现金支付已经付清了这张单；502：通道暂时查不到——
     *                           这时不扣款，宁可让买家稍后再试，也不冒两次付款的险
     */
    private OrderView pay(long buyerId, long orderId, PaymentMethod method, Consumer<ShopOrder> debit) {
        requirePayable(orders.findById(orderId), buyerId, method);
        if (!cashPayments.confirmUnpaid(orderId)) {
            throw new BusinessException(409, "commerce.order.already_paid", "订单已通过现金支付付清，请勿重复付款");
        }
        return transactions.execute(status -> {
            // 问通道到锁单之间，通知或另一个请求可能已经把它付清或取消了：锁住之后再确认一遍
            ShopOrder order = requirePayable(orders.findByIdForUpdate(orderId), buyerId, method);
            debit.accept(order);
            return settlePaid(order, method, buyerId);
        });
    }

    /**
     * 能用这种方式付：是自己的、还在待付、每行都有对应的价格。
     * 不存在与无权访问都是 404：订单归谁不该被枚举出来。
     */
    private static ShopOrder requirePayable(Optional<ShopOrder> found, long buyerId, PaymentMethod method) {
        ShopOrder order = found.filter(candidate -> candidate.buyerUserId() == buyerId)
                .orElseThrow(() -> new BusinessException(404, "commerce.order.not_found", "订单不存在"));
        if (!order.isPendingPayment()) {
            throw new BusinessException(409, "commerce.order.invalid_transition", "当前状态的订单不能支付");
        }
        order.requirePayableBy(method);
        return order;
    }

    private OrderView settlePaid(ShopOrder order, PaymentMethod method, long buyerId) {
        order.markPaid(method, clock.instant());
        ShopOrder saved = orders.save(order);
        orders.appendEvent(saved.id(), OrderStatus.PENDING_PAYMENT, OrderStatus.PAID,
                OrderActor.BUYER, buyerId, null);
        cashPayments.closeOpenPayments(saved.id());
        notifier.paid(saved);
        return OrderViews.of(saved, merchants.summaryOf(saved.merchantId()).orElse(null));
    }
}
