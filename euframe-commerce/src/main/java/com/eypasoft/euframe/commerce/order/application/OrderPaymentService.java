package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.order.application.port.out.CashPaymentPort;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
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
 * 使用积分或余额支付订单。
 *
 * <p>扣款前在事务外调用 {@link CashPaymentPort#confirmUnpaid}，避免重复结清已在现金通道付款的订单。
 * 随后锁定订单，在同一事务内扣款、标记已付并关闭现金支付尝试；钱包以订单号保证幂等。</p>
 *
 * <p>关闭尝试后收到的迟到付款登记为待退款，不再次结清订单。</p>
 */
@Service
public class OrderPaymentService {

    private final OrderPersistencePort orders;
    private final WalletPayment walletPayment;
    private final CashPaymentPort cashPayments;
    private final RuntimeSettingsProvider runtimeSettings;
    private final MerchantDirectory merchants;
    private final OrderNotifier notifier;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Autowired
    public OrderPaymentService(OrderPersistencePort orders, WalletPayment walletPayment, CashPaymentPort cashPayments,
                               RuntimeSettingsProvider runtimeSettings, MerchantDirectory merchants,
                               OrderNotifier notifier, PlatformTransactionManager transactionManager) {
        this(orders, walletPayment, cashPayments, runtimeSettings, merchants, notifier,
                new TransactionTemplate(transactionManager), Clock.systemUTC());
    }

    OrderPaymentService(OrderPersistencePort orders, WalletPayment walletPayment, CashPaymentPort cashPayments,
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
        return OrderViews.of(saved, merchants.summaryOf(saved.merchantId()).orElse(null),
                runtimeSettings.allowPointsPayment());
    }
}
