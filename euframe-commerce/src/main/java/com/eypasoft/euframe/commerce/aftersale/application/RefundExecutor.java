package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSaleStoragePort;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.RefundStoragePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.aftersale.domain.Refund;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.RefundProgress;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.commerce.order.application.OrderNotifier;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderStoragePort;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient.EpayRefundResult;
import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient.RefundOutcome;
import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptStoragePort;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
import com.eypasoft.euframe.commerce.product.application.port.out.StockPort;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.user.api.WalletPayment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 退款的执行：售后的整单原路退款，与退回收到了却没能入账的现金。
 *
 * <h2>两步走</h2>
 * <p>积分与余额在站内钱包里一步退完：与售后进入退款同一个事务，钱包流水以退款单号为幂等键。
 * 现金要调支付通道，而易支付的退款接口不收我们的退款单号，同一笔钱请求两次，通道未必拦得住，所以分两步：
 * 先在事务里记下一笔「处理中」，提交之后再调通道（{@link #callChannel}），拿到答复另开事务落下结论。
 * 结论不明的记 UNKNOWN，绝不自动重试，等平台到通道后台核对（{@link #resolve}）；
 * 进程恰好死在两步之间、一直停在处理中的，由 {@link #markStale} 交给人工。</p>
 *
 * <h2>先锁订单</h2>
 * <p>与支付、取消、发货、售后同一个锁顺序：先锁订单行，再动售后单、退款记录、收款与钱包。
 * 事务里头一次读售后单、退款记录与收款，都在锁住订单之后——读到的一定是最新的。</p>
 */
@Component
class RefundExecutor {

    private static final Logger log = LoggerFactory.getLogger(RefundExecutor.class);

    /** 钱包流水的业务类型：售后把买家为订单付出的积分、余额退回去。 */
    static final String WALLET_BUSINESS_TYPE = "ORDER_REFUND";

    /** 处理中超过这么久仍没有结论，就是调通道的途中进程没了。通道请求最长十几秒，十分钟绰绰有余。 */
    static final Duration STALE_AFTER = Duration.ofMinutes(10);

    private static final DateTimeFormatter REFUND_NO_TIME =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final int ORDER_NOTE_MAX_LENGTH = 300;
    private static final int AFTER_SALE_NOTE_MAX_LENGTH = 500;

    private final AfterSaleStoragePort afterSales;
    private final RefundStoragePort refunds;
    private final OrderStoragePort orders;
    private final PaymentAttemptStoragePort attempts;
    private final StockPort stock;
    private final WalletPayment wallet;
    private final EpayClient epay;
    private final RuntimeSettingsProvider runtimeSettings;
    private final OrderNotifier notifier;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Autowired
    RefundExecutor(AfterSaleStoragePort afterSales, RefundStoragePort refunds, OrderStoragePort orders,
                   PaymentAttemptStoragePort attempts, StockPort stock, WalletPayment wallet, EpayClient epay,
                   RuntimeSettingsProvider runtimeSettings, OrderNotifier notifier,
                   PlatformTransactionManager transactionManager) {
        this(afterSales, refunds, orders, attempts, stock, wallet, epay, runtimeSettings, notifier,
                new TransactionTemplate(transactionManager), Clock.systemUTC());
    }

    RefundExecutor(AfterSaleStoragePort afterSales, RefundStoragePort refunds, OrderStoragePort orders,
                   PaymentAttemptStoragePort attempts, StockPort stock, WalletPayment wallet, EpayClient epay,
                   RuntimeSettingsProvider runtimeSettings, OrderNotifier notifier,
                   TransactionOperations transactions, Clock clock) {
        this.afterSales = afterSales;
        this.refunds = refunds;
        this.orders = orders;
        this.attempts = attempts;
        this.stock = stock;
        this.wallet = wallet;
        this.epay = epay;
        this.runtimeSettings = runtimeSettings;
        this.notifier = notifier;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** 要调通道的那一笔：调通道只需要这几样，不必带着整条记录出事务。 */
    record ChannelRefund(long refundId, long orderId, String tradeNo, BigDecimal amount) { }

    /**
     * 售后单刚进入退款：整单原路退。必须在已锁住订单与售后单的事务里调用。
     *
     * @return 现金退款要调通道的那一笔，调用方在事务提交之后交给 {@link #callChannel}；
     *         积分与余额已当场退完、售后与订单已办结时为 null
     */
    ChannelRefund start(AfterSale sale, ShopOrder order) {
        Instant now = clock.instant();
        String refundNo = nextRefundNo(now);
        return switch (order.paymentMethod()) {
            case POINTS -> {
                Refund refund = refunds.save(Refund.ofPoints(refundNo, order.id(), sale.id(), order.totalPoints(), now));
                wallet.refundPoints(order.buyerUserId(), order.totalPoints(), WALLET_BUSINESS_TYPE, refundNo,
                        walletNote(order));
                settleInWallet(refund, order, now);
                yield null;
            }
            case BALANCE -> {
                Refund refund = refunds.save(Refund.ofBalance(refundNo, order.id(), sale.id(), order.totalAmount(), now));
                wallet.creditBalance(order.buyerUserId(), order.totalAmount(), WALLET_BUSINESS_TYPE, refundNo,
                        walletNote(order));
                settleInWallet(refund, order, now);
                yield null;
            }
            case CASH -> {
                // 每张单至多一笔结清它的收款（uk_payment_attempt_order_paid），钱从哪笔来就退回哪笔
                PaymentAttempt receipt = attempts.findByOrder(order.id()).stream()
                        .filter(attempt -> attempt.status() == PaymentAttemptStatus.PAID)
                        .findFirst()
                        .orElseThrow(() -> new BusinessException(409, "commerce.refund.payment_evidence_missing",
                                "订单已付款，但缺少可用于自动退款的支付交易记录，请联系平台核对"));
                requireRefundChannel(receipt);
                Refund refund = refunds.save(Refund.ofCash(refundNo, order.id(), sale.id(), receipt.id(),
                        receipt.amount(), now));
                yield new ChannelRefund(refund.id(), order.id(), receipt.channelTradeNo(), receipt.amount());
            }
        };
    }

    /**
     * 调通道退款，另开事务落下结论。必须在事务外调用：退款请求是一次网络调用，不能占着数据库连接等。
     *
     * <p>通道没配置时不发请求，直接记为没退成（钱没动）：配好通道后由平台重退，
     * 或到通道后台手工退掉之后记为已退。</p>
     */
    void callChannel(ChannelRefund pending) {
        EpaySettings settings = runtimeSettings.epay();
        EpayRefundResult answer = settings.configured()
                ? epay.refund(settings, pending.tradeNo(), pending.amount())
                : new EpayRefundResult(RefundOutcome.REJECTED, "支付通道未配置", Map.of());
        transactions.executeWithoutResult(status -> record(pending, answer));
    }

    /** 售后的退款没退成（通道拒绝、未配置），修好原因后由平台重新发起。 */
    void retry(long afterSaleId, long adminUserId) {
        AfterSale snapshot = afterSales.findById(afterSaleId).orElseThrow(AfterSaleWorkflow::notFound);
        ChannelRefund pending = transactions.execute(status -> {
            ShopOrder order = lockOrder(snapshot.orderId());
            AfterSale sale = afterSales.findByIdForUpdate(afterSaleId).orElseThrow(AfterSaleWorkflow::notFound);
            if (sale.status() != AfterSaleStatus.REFUNDING) {
                throw new BusinessException(409, "commerce.refund.not_retryable", "这张售后不在退款中，不需要重新退款");
            }
            for (Refund earlier : refunds.findByAfterSale(afterSaleId)) {
                if (earlier.status() != RefundStatus.FAILED) throw stillLive(earlier);
            }
            afterSales.appendRefundProgress(afterSaleId, RefundProgress.RETRIED, OrderActor.ADMIN, adminUserId,
                    "平台重新发起退款");
            return start(sale, order);
        });
        if (pending != null) callChannel(pending);
    }

    /**
     * 退回一笔收到了、却没能入账的现金（订单已取消或已用别的方式付清时到账的钱），整笔原路退回。
     *
     * @throws BusinessException 404 收款不存在；409 这笔钱不需要退、已经退回，或已有一笔退款在处理
     */
    Refund returnUnapplied(String payNo, OrderActor actor, Long actorId) {
        PaymentAttempt snapshot = attempts.findByPayNo(payNo).orElseThrow(() ->
                new BusinessException(404, "commerce.payment.not_found", "收款记录不存在"));
        ChannelRefund pending = transactions.execute(status -> {
            ShopOrder order = lockOrder(snapshot.orderId());
            PaymentAttempt receipt = attempts.findByPayNo(payNo).orElseThrow();
            if (receipt.status() == PaymentAttemptStatus.RETURNED) {
                throw new BusinessException(409, "commerce.refund.already_returned", "这笔款项已经退回");
            }
            if (receipt.status() != PaymentAttemptStatus.UNAPPLIED) {
                throw new BusinessException(409, "commerce.refund.not_unapplied",
                        "这笔收款已结清订单或没有收到钱，不需要退回");
            }
            requireRefundChannel(receipt);
            Optional<Refund> live = refunds.findLiveByPaymentAttempt(receipt.id());
            if (live.isPresent()) throw stillLive(live.get());
            Instant now = clock.instant();
            Refund refund = refunds.save(Refund.ofCash(nextRefundNo(now), order.id(), null, receipt.id(),
                    receipt.amount(), now));
            orders.appendEvent(order.id(), order.status(), order.status(), actor, actorId,
                    "发起退回没能入账的现金 " + receipt.amount().toPlainString() + " 元（退款单号 " + refund.refundNo() + "）");
            return new ChannelRefund(refund.id(), order.id(), receipt.channelTradeNo(), receipt.amount());
        });
        callChannel(pending);
        return refunds.findById(pending.refundId()).orElseThrow();
    }

    private static void requireRefundChannel(PaymentAttempt receipt) {
        if (!"EPAY".equals(receipt.channel())) {
            throw new BusinessException(409, "commerce.refund.channel_unavailable",
                    "该笔收款的支付通道尚未接入自动退款，请联系平台核对");
        }
    }

    /**
     * 人工核对的结论（平台到通道后台看过之后）。记为已退：售后与订单随之办结，或那笔没能入账的收款记为已退回；
     * 记为没退：留痕，之后可以重新发起。
     */
    Refund resolve(long refundId, boolean refunded, String note, long adminUserId) {
        Refund snapshot = refunds.findById(refundId).orElseThrow(() ->
                new BusinessException(404, "commerce.refund.not_found", "退款记录不存在"));
        return transactions.execute(status -> {
            ShopOrder order = lockOrder(snapshot.orderId());
            Refund refund = refunds.findById(refundId).orElseThrow();
            if (refunded && refund.status() == RefundStatus.FAILED) {
                // 失败之后又发起过一笔：这笔钱以那一笔为准，不能两笔都记成已退
                Optional<Refund> later = otherLiveRefund(refund);
                if (later.isPresent()) {
                    throw new BusinessException(409, "commerce.refund.superseded",
                            "这笔钱之后又发起过退款（" + later.get().refundNo() + "），不能再把这一笔记为已退");
                }
            }
            Instant now = clock.instant();
            refund.resolve(refunded, note, now);
            Refund saved = refunds.save(refund);
            String evidence = "平台核对：" + note.strip();
            if (refunded) {
                settle(saved, order, OrderActor.ADMIN, adminUserId, evidence, now);
            } else {
                noteSetback(saved, order, OrderActor.ADMIN, adminUserId, "退款没有成功，可以重新发起。" + evidence);
            }
            return saved;
        });
    }

    /**
     * 处理中太久没有结论的退款（调通道的途中进程没了）：改成结果不明，交人工核对。
     * 不知道通道收没收到那次请求，所以绝不能再退一次。
     */
    void markStale(Refund snapshot) {
        transactions.executeWithoutResult(status -> {
            ShopOrder order = lockOrder(snapshot.orderId());
            Refund refund = refunds.findById(snapshot.id()).orElseThrow();
            if (refund.status() != RefundStatus.PROCESSING) return;
            refund.markUnknown("处理中超过 " + STALE_AFTER.toMinutes() + " 分钟仍没有结论：调用通道的途中服务中断，"
                    + "不知道通道是否收到了退款请求", null);
            refunds.save(refund);
            log.error("refund stalled in processing, handed to manual check refundNo={}", refund.refundNo());
            noteSetback(refund, order, OrderActor.SYSTEM, null, "处理中太久没有结论，等平台到通道后台核对");
        });
    }

    // ------------------------------------------------------------------
    // 落账
    // ------------------------------------------------------------------

    private void record(ChannelRefund pending, EpayRefundResult answer) {
        ShopOrder order = lockOrder(pending.orderId());
        Refund refund = refunds.findById(pending.refundId()).orElseThrow();
        if (refund.status() != RefundStatus.PROCESSING) {
            // 处理中太久、已交给人工（见 markStale）：通道这时才答复，把答复留给核对的人，结论由人来下
            log.error("epay refund answered after manual handover refundNo={} status={} outcome={} message={}",
                    refund.refundNo(), refund.status(), answer.outcome(), answer.message());
            orders.appendEvent(order.id(), order.status(), order.status(), OrderActor.SYSTEM, null,
                    clip("退款单 " + refund.refundNo() + " 迟到的通道答复：" + answer.outcome() + "（"
                            + answer.message() + "）", ORDER_NOTE_MAX_LENGTH));
            return;
        }
        Instant now = clock.instant();
        switch (answer.outcome()) {
            case SUCCEEDED -> {
                refund.succeed(answer.raw(), now);
                settle(refunds.save(refund), order, OrderActor.SYSTEM, null, null, now);
            }
            case REJECTED -> {
                refund.fail(answer.message(), answer.raw(), now);
                Refund saved = refunds.save(refund);
                log.warn("epay refund rejected refundNo={} message={}", saved.refundNo(), answer.message());
                noteSetback(saved, order, OrderActor.SYSTEM, null,
                        "现金退款没有成功（" + saved.failureReason() + "），钱没有动，等平台处理");
            }
            case UNKNOWN -> {
                refund.markUnknown(answer.message(), answer.raw());
                Refund saved = refunds.save(refund);
                log.error("epay refund outcome unknown refundNo={} message={}", saved.refundNo(), answer.message());
                noteSetback(saved, order, OrderActor.SYSTEM, null,
                        "现金退款结果不明（" + saved.failureReason() + "），等平台到通道后台核对");
            }
        }
    }

    private void settleInWallet(Refund refund, ShopOrder order, Instant now) {
        refund.succeed(null, now);
        settle(refunds.save(refund), order, OrderActor.SYSTEM, null, null, now);
    }

    /**
     * 钱退回了：售后与订单办结（从没发过货的回补库存），或把那笔没能入账的收款记为已退回。
     * 在锁住订单的事务里调用。
     *
     * @param remark 附在留痕后面的话（平台核对的依据）；没有时为 null
     */
    private void settle(Refund refund, ShopOrder order, OrderActor actor, Long actorId, String remark, Instant now) {
        String what = describe(refund) + (remark == null ? "" : "。" + remark);
        if (refund.afterSaleId() == null) {
            PaymentAttempt receipt = attempts.findAllByIds(List.of(refund.paymentAttemptId())).getFirst();
            receipt.markReturned();
            attempts.save(receipt);
            orders.appendEvent(order.id(), order.status(), order.status(), actor, actorId,
                    clip("没能入账的现金已原路" + what, ORDER_NOTE_MAX_LENGTH));
            notifier.paymentReturned(order, refund.amount(), refund.refundNo());
            return;
        }
        AfterSale sale = afterSales.findByIdForUpdate(refund.afterSaleId()).orElseThrow();
        sale.refunded(now);
        afterSales.save(sale);
        afterSales.appendEvent(sale.id(), AfterSaleStatus.REFUNDING, AfterSaleStatus.REFUNDED, actor, actorId,
                clip(what, AFTER_SALE_NOTE_MAX_LENGTH));
        OrderStatus from = order.status();
        if (order.markRefunded()) restock(order, now);
        orders.save(order);
        orders.appendEvent(order.id(), from, OrderStatus.REFUNDED, actor, actorId,
                clip("售后退款完成，" + what, ORDER_NOTE_MAX_LENGTH));
        notifier.refunded(order, sale.id(), refund.amount(), refund.points());
    }

    /** 没退成或结果不明：售后单留痕（仍是退款中，进展随这笔退款的状态），退回未入账现金的记在订单上。 */
    private void noteSetback(Refund refund, ShopOrder order, OrderActor actor, Long actorId, String note) {
        String withNumber = "退款单号 " + refund.refundNo() + "：" + note;
        if (refund.afterSaleId() != null) {
            RefundProgress progress = refund.status() == RefundStatus.UNKNOWN ? RefundProgress.UNKNOWN
                    : RefundProgress.FAILED;
            afterSales.appendRefundProgress(refund.afterSaleId(), progress, actor, actorId,
                    clip(withNumber, AFTER_SALE_NOTE_MAX_LENGTH));
        } else {
            orders.appendEvent(order.id(), order.status(), order.status(), actor, actorId,
                    clip(withNumber, ORDER_NOTE_MAX_LENGTH));
        }
    }

    /** 没发过货就退了款：货还在店里，库存加回去。规格已被删除（skuId 置空）的行无处可补，跳过。 */
    private void restock(ShopOrder order, Instant now) {
        // Match checkout/cancellation lock order, including orders created before that ordering was enforced.
        for (OrderLine line : order.lines().stream().filter(item -> item.skuId() != null)
                .sorted(java.util.Comparator.comparingLong(OrderLine::skuId)).toList()) {
            stock.restore(line.skuId(), line.quantity(), now);
        }
    }

    /** 同一笔钱上，除了这一笔之外没失败的退款（至多一笔）。 */
    private Optional<Refund> otherLiveRefund(Refund refund) {
        List<Refund> siblings = refund.afterSaleId() != null
                ? refunds.findByAfterSale(refund.afterSaleId())
                : refunds.findLiveByPaymentAttempt(refund.paymentAttemptId()).stream().toList();
        return siblings.stream()
                .filter(other -> other.id() != refund.id() && other.status() != RefundStatus.FAILED)
                .findFirst();
    }

    private ShopOrder lockOrder(long orderId) {
        return orders.findByIdForUpdate(orderId).orElseThrow(() ->
                new IllegalStateException("order disappeared under a refund: " + orderId));
    }

    private static BusinessException stillLive(Refund refund) {
        String state = refund.status() == RefundStatus.UNKNOWN ? "结果不明，请先到通道后台核对"
                : refund.status() == RefundStatus.SUCCEEDED ? "已经退回" : "正在处理";
        return new BusinessException(409, "commerce.refund.in_progress",
                "这笔钱已有一笔退款（" + refund.refundNo() + "）" + state);
    }

    /** 「退回 12.50 元（退款单号 RF…）」或「退回 300 积分（退款单号 RF…）」。 */
    private static String describe(Refund refund) {
        String value = refund.points() != null ? refund.points() + " 积分" : refund.amount().toPlainString() + " 元";
        return "退回 " + value + "（退款单号 " + refund.refundNo() + "）";
    }

    private static String walletNote(ShopOrder order) {
        return "商城订单 " + order.orderNo() + " 售后退款";
    }

    /** 退款单号 = RF + 秒级时间（UTC）+ 8 位随机段。真撞上 uk_refund_no，事务回滚、再点一次即可。 */
    private static String nextRefundNo(Instant now) {
        return "RF" + REFUND_NO_TIME.format(now) + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String clip(String text, int maxLength) {
        return text.length() <= maxLength ? text : text.substring(0, maxLength - 1) + "…";
    }
}
