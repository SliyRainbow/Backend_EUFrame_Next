package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.order.application.OrderNotifier;
import com.eypasoft.euframe.commerce.order.application.port.out.CashPaymentPort;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptPersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * 现金支付落账与订单支付状态核对，实现 {@link CashPaymentPort}。
 *
 * <p>通知、主动核对及关单前检查统一通过 {@link #recordReceived} 落账。
 * 写入先通过 {@link OrderPersistencePort#findByIdForUpdate} 锁定订单，再读取支付尝试；
 * 订单已无法结清时将收款登记为待退款，避免与取消或其他支付方式冲突。</p>
 *
 * <p>通道网络查询在数据库事务外执行，取得结果后以短事务落账。</p>
 */
@Component
class CashPaymentSettlement implements CashPaymentPort {

    private static final Logger log = LoggerFactory.getLogger(CashPaymentSettlement.class);

    private final OrderPersistencePort orders;
    private final PaymentAttemptPersistencePort attempts;
    private final EpayClient epayClient;
    private final RuntimeSettingsProvider runtimeSettings;
    private final OrderNotifier notifier;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Autowired
    CashPaymentSettlement(OrderPersistencePort orders, PaymentAttemptPersistencePort attempts, EpayClient epayClient,
                          RuntimeSettingsProvider runtimeSettings, OrderNotifier notifier,
                          PlatformTransactionManager transactionManager) {
        this(orders, attempts, epayClient, runtimeSettings, notifier, new TransactionTemplate(transactionManager),
                Clock.systemUTC());
    }

    CashPaymentSettlement(OrderPersistencePort orders, PaymentAttemptPersistencePort attempts, EpayClient epayClient,
                          RuntimeSettingsProvider runtimeSettings, OrderNotifier notifier,
                          TransactionOperations transactions, Clock clock) {
        this.orders = orders;
        this.attempts = attempts;
        this.epayClient = epayClient;
        this.runtimeSettings = runtimeSettings;
        this.notifier = notifier;
        this.transactions = transactions;
        this.clock = clock;
    }

    // ------------------------------------------------------------------
    // 订单一侧（CashPaymentPort）
    // ------------------------------------------------------------------

    @Override
    public boolean confirmUnpaid(long orderId) {
        // 从没发起过现金支付就没有进行中的链接：钱不可能在路上
        for (PaymentAttempt open : attempts.findOpenByOrder(orderId)) {
            if (syncWithChannel(open)) return false;
        }
        return true;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void closeOpenPayments(long orderId) {
        closeOpen(orderId);
    }

    // ------------------------------------------------------------------
    // 支付一侧（PaymentService 用）
    // ------------------------------------------------------------------

    /**
     * 向通道查这笔尝试，通道说已收款就落账。在事务外调用。
     *
     * @return 通道是否已经收到这笔钱
     * @throws BusinessException 502：查不到，或通道报的金额与账面不符——这两种都不能当成「没付」
     */
    boolean syncWithChannel(PaymentAttempt attempt) {
        requireSupportedChannel(attempt);
        EpaySettings settings = runtimeSettings.epay();
        if (!settings.configured()) {
            throw new BusinessException(503, "commerce.payment.not_configured", "现金支付暂未配置");
        }
        EpayClient.EpayOrderQueryResult result = epayClient.queryOrder(settings, attempt.payNo());
        if (!result.paid()) return false;
        if (!EpayPaymentForms.amountMatches(attempt.amount(), Objects.toString(result.raw().get("money"), null))) {
            log.warn("epay sync rejected payNo={} reason=amount_mismatch", attempt.payNo());
            throw new BusinessException(502, "commerce.payment.query_failed", "支付金额校验失败，请联系客服核实");
        }
        recordReceived(attempt, result.tradeNo(), result.raw());
        return true;
    }

    /**
     * 通道确认收款后的唯一落账路径。
     *
     * <p>订单仍待付：结清它，并关掉这张单的其它链接——哪怕钱是从一个已被挤掉关闭的旧链接付来的，
     * 它也是按订单金额收的，照样作数。订单已取消或已用别的方式付清：把钱记成「未入账、待退款」，
     * 绝不再结算一次，也绝不因此失败：失败会让通道一遍遍重发通知，这笔真实到账的钱却永远记不下来。</p>
     *
     * @param snapshot 事务外读到的尝试，只用来定位；落账前会在锁住订单之后重新读取
     */
    void recordReceived(PaymentAttempt snapshot, String tradeNo, Map<String, Object> raw) {
        transactions.executeWithoutResult(status -> {
            ShopOrder order = lockOrderOf(snapshot);
            PaymentAttempt attempt = reload(snapshot);
            requireSupportedChannel(attempt);
            // 并发的重复通知：先到的那个已经记过了
            if (attempt.hasRecordedTrade(tradeNo)) return;
            if (attempt.hasReceivedMoney()) {
                recordSecondTrade(order, attempt, tradeNo);
                return;
            }
            Instant now = clock.instant();
            if (order.isPendingPayment()) {
                attempt.settle(tradeNo, raw, now);
                attempts.save(attempt);
                order.markPaid(PaymentMethod.CASH, now);
                orders.save(order);
                // 其它链接不能再结清这张单：关掉，之后在上面付的钱记成待退款
                closeOpen(order.id());
                orders.appendEvent(order.id(), OrderStatus.PENDING_PAYMENT, OrderStatus.PAID,
                        OrderActor.SYSTEM, null, "渠道 " + attempt.channel() + " 流水号 " + tradeNo);
                notifier.paid(order);
                return;
            }
            attempt.recordUnapplied(tradeNo, raw, now);
            attempts.save(attempt);
            log.warn("epay payment unapplied payNo={} orderStatus={}", attempt.payNo(), order.status());
            orders.appendEvent(order.id(), order.status(), order.status(), OrderActor.SYSTEM, null,
                    unappliedNote(order, attempt, tradeNo));
            notifier.paymentUnapplied(order, attempt.amount(), tradeNo);
        });
    }

    private static void requireSupportedChannel(PaymentAttempt attempt) {
        if (!"EPAY".equals(attempt.channel())) {
            throw new BusinessException(409, "commerce.payment.channel_unavailable", "该笔收款的支付通道尚未接入查单");
        }
    }

    /**
     * 记一次没有结算的通知（金额不符、交易未成功）：留原始报文与计数，供对账复盘。
     *
     * <p>同样先锁订单：不锁的话，这里读到的尝试可能是并发落账之前的那一份，存回去就把收款记录盖掉了。</p>
     */
    void noteUnsettled(PaymentAttempt snapshot, Map<String, Object> raw) {
        transactions.executeWithoutResult(status -> {
            lockOrderOf(snapshot);
            PaymentAttempt attempt = reload(snapshot);
            attempt.recordNotify(raw);
            attempts.save(attempt);
        });
    }

    /**
     * 同一个支付单号收到第二笔钱。易支付协议没有承诺一个 out_trade_no 只成交一次，个别实现允许
     * 同一单号重复下单；一笔尝试只记得下一笔收款，这一笔记进订单事件并告警，由人工按流水号退回。
     */
    private void recordSecondTrade(ShopOrder order, PaymentAttempt attempt, String tradeNo) {
        if (!attempts.recordAdditionalReceipt(attempt.id(), tradeNo)) return;
        log.error("epay payment received twice payNo={} recordedTradeNo={} tradeNo={}",
                attempt.payNo(), attempt.channelTradeNo(), tradeNo);
        orders.appendEvent(order.id(), order.status(), order.status(), OrderActor.SYSTEM, null,
                received(attempt, tradeNo) + "，同一支付单此前已收过款，款项未入账，需退款");
        notifier.paymentUnapplied(order, attempt.amount(), tradeNo);
    }

    private void closeOpen(long orderId) {
        for (PaymentAttempt open : attempts.findOpenByOrder(orderId)) {
            open.close();
            attempts.save(open);
        }
    }

    private ShopOrder lockOrderOf(PaymentAttempt attempt) {
        return orders.findByIdForUpdate(attempt.orderId()).orElseThrow(() ->
                new IllegalStateException("order disappeared for attempt: " + attempt.id()));
    }

    private PaymentAttempt reload(PaymentAttempt snapshot) {
        return attempts.findByPayNo(snapshot.payNo()).orElseThrow(() ->
                new IllegalStateException("payment attempt disappeared: " + snapshot.id()));
    }

    private static String unappliedNote(ShopOrder order, PaymentAttempt attempt, String tradeNo) {
        String why = switch (order.status()) {
            case CANCELLED -> "，订单已取消";
            case REFUNDED -> "，订单已退款";
            default -> "，订单此前已付清";
        };
        return received(attempt, tradeNo) + why + "，款项未入账，需退款";
    }

    private static String received(PaymentAttempt attempt, String tradeNo) {
        return "收到现金支付 " + attempt.amount().toPlainString() + " 元（渠道流水号 " + tradeNo + "）";
    }
}
