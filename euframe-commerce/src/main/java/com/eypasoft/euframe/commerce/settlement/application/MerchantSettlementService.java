package com.eypasoft.euframe.commerce.settlement.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantTier;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.settlement.application.port.out.PayoutPersistencePort.WithdrawalTotals;
import com.eypasoft.euframe.commerce.settlement.application.port.out.PayoutPersistencePort;
import com.eypasoft.euframe.commerce.settlement.application.port.out.SettlementPersistencePort.PendingTotals;
import com.eypasoft.euframe.commerce.settlement.application.port.out.SettlementPersistencePort.SettledTotals;
import com.eypasoft.euframe.commerce.settlement.application.port.out.SettlementPersistencePort;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantFunds;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantSettlement;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.WalletPayment;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 在售后期限结束后将已完成订单结算给商户。
 *
 * <p>结算须满足 {@link AfterSale#AFTER_RECEIPT_WINDOW} 和 {@link #SAFETY_MARGIN}，且没有进行中的售后。
 * 积分全额记入店主账户；现金或余额仅对商品金额计提佣金，运费归店铺。</p>
 *
 * <p>写入先锁订单，再核验售后与记账；已结算订单不可退款。</p>
 */
@Service
public class MerchantSettlementService {

    /** 售后期限过了之后再等这么久才结算：各实例的时钟难免有偏差，结算不能与最后一刻的售后申请撞在一起。 */
    static final Duration SAFETY_MARGIN = Duration.ofHours(1);

    /** 积分记给店主时的钱包流水类型。 */
    static final String POINTS_BUSINESS_TYPE = "MERCHANT_SETTLEMENT";

    private final SettlementPersistencePort settlements;
    private final PayoutPersistencePort payouts;
    private final OrderPersistencePort orders;
    private final AfterSalePersistencePort afterSales;
    private final MerchantPersistencePort merchants;
    private final MerchantWorkspaceService workspace;
    private final WalletPayment wallet;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Autowired
    MerchantSettlementService(SettlementPersistencePort settlements, PayoutPersistencePort payouts, OrderPersistencePort orders,
                              AfterSalePersistencePort afterSales, MerchantPersistencePort merchants,
                              MerchantWorkspaceService workspace, WalletPayment wallet,
                              PlatformTransactionManager transactionManager) {
        this(settlements, payouts, orders, afterSales, merchants, workspace, wallet,
                new TransactionTemplate(transactionManager), Clock.systemUTC());
    }

    MerchantSettlementService(SettlementPersistencePort settlements, PayoutPersistencePort payouts, OrderPersistencePort orders,
                              AfterSalePersistencePort afterSales, MerchantPersistencePort merchants,
                              MerchantWorkspaceService workspace, WalletPayment wallet,
                              TransactionOperations transactions, Clock clock) {
        this.settlements = settlements;
        this.payouts = payouts;
        this.orders = orders;
        this.afterSales = afterSales;
        this.merchants = merchants;
        this.workspace = workspace;
        this.wallet = wallet;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** 收货早于这个时刻的单才到了结算的时候。 */
    Instant receivedBefore() {
        return clock.instant().minus(AfterSale.AFTER_RECEIPT_WINDOW).minus(SAFETY_MARGIN);
    }

    /** 一次批量结算开始前加载全部分级抽成，避免逐单持锁重复扫表。 */
    Map<String, MerchantTier> loadTiersByCode() {
        return merchants.findTiers().stream()
                .collect(Collectors.toMap(MerchantTier::code, Function.identity()));
    }

    /**
     * 以独立事务结算单笔订单（供单笔调用方使用）。
     *
     * @return 满足条件且本次完成结算时为 true；订单已结算或存在售后等情况时为 false
     */
    public boolean settle(long orderId) {
        return settle(orderId, loadTiersByCode());
    }

    /**
     * 由 {@link MerchantSettlementJob} 逐单调用，使用本轮预加载的商户分级以独立事务结算订单。
     *
     * @return 满足条件且本次完成结算时为 true；订单已结算或存在售后等情况时为 false
     */
    boolean settle(long orderId, Map<String, MerchantTier> tiersByCode) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            ShopOrder order = orders.findByIdForUpdate(orderId).orElse(null);
            if (order == null || !isDue(order) || afterSales.findOpenByOrder(orderId).isPresent()) return false;
            Merchant shop = merchants.findAllByIds(List.of(order.merchantId())).stream().findFirst()
                    .orElseThrow(() -> new IllegalStateException("order without its shop: " + orderId));
            Instant now = clock.instant();
            MerchantSettlement settlement = order.paymentMethod() == PaymentMethod.POINTS
                    ? MerchantSettlement.ofPoints(order.id(), shop.id(), order.totalPoints(), now)
                    : MerchantSettlement.ofMoney(order.id(), shop.id(), order.paymentMethod(), order.totalAmount(),
                            order.shippingAmount(), commissionRateOf(shop, tiersByCode), now);
            order.markSettled(now);
            orders.save(order);
            settlements.save(settlement);
            if (settlement.points() != null) {
                // 键带前缀：店主也可能在自己店里买过东西，订单号本身已是那笔扣款的键
                wallet.settlePoints(shop.ownerUserId(), settlement.points(), POINTS_BUSINESS_TYPE,
                        "SETTLE:" + order.orderNo(), "商城订单 " + order.orderNo() + " 结算");
            }
            return true;
        }));
    }

    /** 本店的结算记录，新的在前。 */
    @Transactional(readOnly = true)
    public PageResult<SettlementView> listMine(long userId, PageWindow window) {
        long merchantId = workspace.requireMerchant(userId).id();
        PageResult<MerchantSettlement> page = settlements.findByMerchant(merchantId, window);
        Map<Long, String> orderNos = orders.findOrderNosByIds(
                page.content().stream().map(MerchantSettlement::orderId).distinct().toList());
        return page.map(settlement -> SettlementView.of(settlement, orderNos.get(settlement.orderId())));
    }

    /** 本店的钱：累计结算了多少、被抽成多少、还有多少在路上、提现了多少、还能提多少。 */
    @Transactional(readOnly = true)
    public SettlementSummary summaryOf(long userId) {
        return summaryOfShop(workspace.requireMerchant(userId).id());
    }

    /** 某家店的钱（平台查看店铺时同一个口径）。可提现由 {@link MerchantFunds} 算，与申请提现时的判断同一个算法。 */
    @Transactional(readOnly = true)
    public SettlementSummary summaryOfShop(long merchantId) {
        SettledTotals settled = settlements.settledTotalsOf(merchantId);
        PendingTotals pending = settlements.pendingTotalsOf(merchantId);
        WithdrawalTotals withdrawals = payouts.withdrawalTotalsOf(merchantId);
        MerchantFunds funds = new MerchantFunds(settled.netAmount(), withdrawals.withdrawing(), withdrawals.paid());
        return new SettlementSummary(settled.netAmount(), settled.commissionAmount(), settled.points(),
                settled.orders(), pending.amount(), pending.points(), funds.withdrawingAmount(),
                funds.withdrawnAmount(), funds.availableAmount());
    }

    /** 到了结算的时候：已完成、还没结算、收货早于期限。 */
    private boolean isDue(ShopOrder order) {
        if (!order.automaticSettlement() || order.status() != OrderStatus.FULFILLED || order.settledAt() != null) return false;
        Instant received = order.shipment() == null ? null : order.shipment().confirmedAt();
        return received != null && received.isBefore(receivedBefore());
    }

    private BigDecimal commissionRateOf(Merchant shop, Map<String, MerchantTier> tiersByCode) {
        MerchantTier tier = tiersByCode.get(shop.tierCode());
        if (tier == null) throw new IllegalStateException("shop tier missing: " + shop.tierCode());
        return tier.commissionRate();
    }

    /**
     * 一条结算记录的只读形态。
     *
     * @param orderNo 订单号；订单查不到（不该发生）时为 null
     */
    public record SettlementView(long id, long orderId, String orderNo, PaymentMethod paymentMethod,
                                 BigDecimal grossAmount, BigDecimal shippingAmount, BigDecimal commissionRate,
                                 BigDecimal commissionAmount, BigDecimal netAmount, Long points, Instant settledAt) {
        static SettlementView of(MerchantSettlement settlement, String orderNo) {
            return new SettlementView(settlement.id(), settlement.orderId(), orderNo, settlement.paymentMethod(),
                    settlement.grossAmount(), settlement.shippingAmount(), settlement.commissionRate(),
                    settlement.commissionAmount(), settlement.netAmount(), settlement.points(),
                    settlement.settledAt());
        }
    }

    /**
     * 店铺的结算概况。
     *
     * @param settledNetAmount        累计结算到手的钱（提现从这里出）
     * @param settledCommissionAmount 累计被抽成的钱
     * @param settledPoints           累计记给店主的积分
     * @param settledOrders           累计结算的单数
     * @param pendingAmount           已付款、还没结算的钱（含还在路上的、售后中的）
     * @param pendingPoints           已付款、还没结算的积分
     * @param withdrawingAmount       已申请、还没办结的提现（排队与打款中）
     * @param withdrawnAmount         平台已经打出去的提现
     * @param availableAmount         可提现
     */
    public record SettlementSummary(BigDecimal settledNetAmount, BigDecimal settledCommissionAmount,
                                    long settledPoints, long settledOrders, BigDecimal pendingAmount,
                                    long pendingPoints, BigDecimal withdrawingAmount, BigDecimal withdrawnAmount,
                                    BigDecimal availableAmount) { }
}
