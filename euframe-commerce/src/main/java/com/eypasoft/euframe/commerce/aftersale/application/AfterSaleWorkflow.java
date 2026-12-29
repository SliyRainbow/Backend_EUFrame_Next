package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.RefundExecutor.ChannelRefund;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSaleEvidenceMediaPort;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.ReturnAddressPersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.aftersale.domain.ReturnDestination;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.AfterSaleType;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.order.application.OrderNotifier;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.function.Predicate;

/**
 * 售后单的一步：先锁订单、再锁售后单，调领域方法迁移，落库、留痕、通知；进入退款的当场发起退款。
 *
 * <p>买家、店主、平台与超时任务的每一个动作都走这里，锁顺序、留痕与通知的规矩只写一遍。
 * 现金退款要调通道，那一步在事务提交之后（{@link RefundExecutor#callChannel}）——
 * 所以调用方不能自己再包一层事务。</p>
 */
@Component
class AfterSaleWorkflow {

    /**
     * 一步动作：调领域方法迁移售后单，返回要留痕的话（没有时为 null）。
     * 拿得到这张单的订单：同意退货要按订单的店铺查退货地址（{@link #returnDestinationOf}）。
     */
    @FunctionalInterface
    interface Step {
        String apply(AfterSale sale, ShopOrder order, Instant now);
    }

    /** 这一步之后的售后单，连同它的订单（组装视图要用）。 */
    record Advanced(AfterSale afterSale, ShopOrder order) { }

    private record Applied(ShopOrder order, ChannelRefund pendingRefund) { }

    private final AfterSalePersistencePort afterSales;
    private final OrderPersistencePort orders;
    private final ReturnAddressPersistencePort returnAddresses;
    private final RefundExecutor refunds;
    private final OrderNotifier notifier;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final MerchantDirectory merchants;
    private final AfterSaleEvidenceMediaPort evidenceMedia;

    @Autowired
    AfterSaleWorkflow(AfterSalePersistencePort afterSales, OrderPersistencePort orders,
                      ReturnAddressPersistencePort returnAddresses, RefundExecutor refunds, OrderNotifier notifier,
                      PlatformTransactionManager transactionManager, MerchantDirectory merchants,
                      AfterSaleEvidenceMediaPort evidenceMedia) {
        this(afterSales, orders, returnAddresses, refunds, notifier, new TransactionTemplate(transactionManager),
                Clock.systemUTC(), merchants, evidenceMedia);
    }

    AfterSaleWorkflow(AfterSalePersistencePort afterSales, OrderPersistencePort orders,
                      ReturnAddressPersistencePort returnAddresses, RefundExecutor refunds, OrderNotifier notifier,
                      PlatformTransactionManager transactionManager) {
        this(afterSales, orders, returnAddresses, refunds, notifier, new TransactionTemplate(transactionManager),
                Clock.systemUTC(), null, null);
    }

    AfterSaleWorkflow(AfterSalePersistencePort afterSales, OrderPersistencePort orders,
                      ReturnAddressPersistencePort returnAddresses, RefundExecutor refunds, OrderNotifier notifier,
                      TransactionOperations transactions, Clock clock) {
        this(afterSales, orders, returnAddresses, refunds, notifier, transactions, clock, null, null);
    }

    AfterSaleWorkflow(AfterSalePersistencePort afterSales, OrderPersistencePort orders,
                      ReturnAddressPersistencePort returnAddresses, RefundExecutor refunds, OrderNotifier notifier,
                      TransactionOperations transactions, Clock clock, MerchantDirectory merchants) {
        this(afterSales, orders, returnAddresses, refunds, notifier, transactions, clock, merchants, null);
    }

    AfterSaleWorkflow(AfterSalePersistencePort afterSales, OrderPersistencePort orders,
                      ReturnAddressPersistencePort returnAddresses, RefundExecutor refunds, OrderNotifier notifier,
                      TransactionOperations transactions, Clock clock, MerchantDirectory merchants,
                      AfterSaleEvidenceMediaPort evidenceMedia) {
        this.afterSales = afterSales;
        this.orders = orders;
        this.returnAddresses = returnAddresses;
        this.refunds = refunds;
        this.notifier = notifier;
        this.transactions = transactions;
        this.clock = clock;
        this.merchants = merchants;
        this.evidenceMedia = evidenceMedia;
    }

    /**
     * 买家、店主或平台的一个动作。
     *
     * @param visibleTo 这张单归不归操作的人；不归他的与不存在的一样是 404
     */
    Advanced advance(long afterSaleId, Predicate<ShopOrder> visibleTo, OrderActor actor, Long actorId, Step step) {
        return advance(afterSaleId, visibleTo, actor, actorId, step, List.of());
    }

    /**
     * 买家、店主或平台的一个动作，可附带该步骤的私有凭证图片。
     *
     * @param visibleTo        这张单归不归操作的人；不归他的与不存在的一样是 404
     * @param evidenceAssetIds 本步附带的私有凭证图片资产编号（可为空）
     */
    Advanced advance(long afterSaleId, Predicate<ShopOrder> visibleTo, OrderActor actor, Long actorId, Step step,
                     List<Long> evidenceAssetIds) {
        List<Long> normalizedEvidence = AfterSaleEvidenceMediaPort.normalizeAssetIds(evidenceAssetIds);
        // 只用来知道该锁哪张订单：订单号不会变，状态在锁住订单之后重新读
        AfterSale snapshot = afterSales.findById(afterSaleId).orElseThrow(AfterSaleWorkflow::notFound);
        Applied applied = transactions.execute(status -> {
            ShopOrder order = orders.findByIdForUpdate(snapshot.orderId()).filter(visibleTo)
                    .orElseThrow(AfterSaleWorkflow::notFound);
            AfterSale sale = afterSales.findByIdForUpdate(afterSaleId).orElseThrow(AfterSaleWorkflow::notFound);
            return apply(sale, order, actor, actorId, step, normalizedEvidence);
        });
        if (applied.pendingRefund() != null) refunds.callChannel(applied.pendingRefund());
        // 现金退款当场退回的话，售后已经办结：返回落库后的样子
        return new Advanced(afterSales.findById(afterSaleId).orElseThrow(), applied.order());
    }

    /**
     * 到期推进（由 {@link AfterSaleTimeoutJob} 逐单调用），每单独立事务。
     * 扫描与处理之间已被人处理掉、或期限被推后了的，什么也不做。
     */
    void expire(AfterSale overdue) {
        Applied applied = transactions.execute(status -> {
            ShopOrder order = orders.findByIdForUpdate(overdue.orderId()).orElseThrow(() ->
                    new IllegalStateException("order disappeared under after-sale " + overdue.id()));
            AfterSale sale = afterSales.findByIdForUpdate(overdue.id()).orElseThrow();
            return apply(sale, order, OrderActor.SYSTEM, null, (current, shopOrder, now) -> {
                String note = expiryNote(current.status());
                return current.expire(now, returnDestinationOf(shopOrder)) ? grantNote(current, note) : null;
            }, List.of());
        });
        if (applied.pendingRefund() != null) refunds.callChannel(applied.pendingRefund());
    }

    boolean isMerchantClosed(ShopOrder order) {
        return merchants != null && merchants.isClosed(order.merchantId());
    }

    /** 这张单的店铺现在的退货地址；店铺已关停或未设置时为 null（直接进入退款）。 */
    ReturnDestination returnDestinationOf(ShopOrder order) {
        if (isMerchantClosed(order)) {
            return null;
        }
        return returnAddresses.findByMerchant(order.merchantId()).map(ReturnDestination::of).orElse(null);
    }

    /**
     * 同意之后的留痕：退货退款因为店铺没有退货地址而直接退款的，要说清楚为什么不必寄回。
     *
     * @param base 这一步本来的留痕；没有时为 null
     */
    static String grantNote(AfterSale granted, String base) {
        if (granted.type() != AfterSaleType.RETURN_AND_REFUND || granted.status() != AfterSaleStatus.REFUNDING) {
            return clipEventNote(base);
        }
        String direct = "店铺没有设置退货地址，不必寄回，直接退款";
        if (base == null || base.isBlank()) {
            return direct;
        }
        String suffix = "；" + direct;
        int maxBaseChars = Math.max(0, 500 - suffix.length());
        String clippedBase = base.length() <= maxBaseChars ? base : base.substring(0, maxBaseChars);
        return clippedBase + suffix;
    }

    private static String clipEventNote(String note) {
        if (note == null || note.length() <= 500) {
            return note;
        }
        return note.substring(0, 500);
    }

    /** 在已锁住订单与售后单的事务里走一步。状态没变（到期推进时已被人处理掉）就什么也不写。 */
    private Applied apply(AfterSale sale, ShopOrder order, OrderActor actor, Long actorId, Step step,
                          List<Long> evidenceAssetIds) {
        AfterSaleStatus from = sale.status();
        String note = step.apply(sale, order, clock.instant());
        if (sale.status() == from) return new Applied(order, null);
        if (!evidenceAssetIds.isEmpty()) {
            if (actorId == null || evidenceMedia == null) {
                throw new BusinessException(400, "commerce.after_sale.evidence_invalid", "当前操作不支持上传凭证图片");
            }
            evidenceMedia.requireUsablePrivateImages(actorId, evidenceAssetIds);
        }
        AfterSale saved = afterSales.save(sale);
        afterSales.appendEvent(saved.id(), from, saved.status(), actor, actorId, note, evidenceAssetIds);
        announce(order, saved, note);
        ChannelRefund pending = saved.status() == AfterSaleStatus.REFUNDING ? refunds.start(saved, order) : null;
        return new Applied(order, pending);
    }

    /** 该让对方知道的几步。退款开始不通知：钱退回时另有通知（{@link OrderNotifier#refunded}）。 */
    private void announce(ShopOrder order, AfterSale sale, String note) {
        switch (sale.status()) {
            case AWAITING_RETURN -> notifier.afterSaleApproved(order, sale.id());
            case REJECTED -> notifier.afterSaleRejected(order, sale.id(), sale.resolutionNote());
            case RETURN_SHIPPED -> notifier.returnShipped(order, sale.id(), sale.returnCarrier(),
                    sale.returnTrackingNo());
            case CLOSED -> notifier.afterSaleClosed(order, sale.id(), note);
            default -> { }
        }
    }

    /** 到期推进的留痕：等的是谁、没等到什么、于是怎样。 */
    private static String expiryNote(AfterSaleStatus waiting) {
        return switch (waiting) {
            case REQUESTED -> "店主逾期未答复，视为同意";
            case REJECTED -> "买家逾期未申请平台介入，售后关闭";
            case AWAITING_RETURN -> "买家逾期未寄回退货，售后关闭";
            case RETURN_SHIPPED -> "店主逾期未确认收到退货，视为收到";
            default -> null;
        };
    }

    static BusinessException notFound() {
        return new BusinessException(404, "commerce.after_sale.not_found", "售后单不存在");
    }
}
