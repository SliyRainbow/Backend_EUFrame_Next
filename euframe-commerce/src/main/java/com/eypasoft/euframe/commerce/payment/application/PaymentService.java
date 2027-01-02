package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.common.model.OnlinePaymentChannel;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.application.OrderViews;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptPersistencePort;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentGroupPersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.EpaySigner;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroup;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroupOrder;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroupStatus;
import com.eypasoft.euframe.common.concurrent.ParallelReads;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * 现金支付（易支付通道）编排：发起、异步通知、主动补单。
 *
 * <p>通知与补单都可能到达，也可能都不到：notify 是主路径，sync 是本地开发
 * （通知打不到本机）与通知丢失时的兜底。两条路径落账都经 {@link CashPaymentSettlement}，
 * 结算语义一字不差。</p>
 *
 * <p>金额只认服务端：支付链接里的金额取自订单总额并带签名，改了链接签名就对不上；
 * 回调与查单再按账面金额逐分比对，对不上的一律不入账。</p>
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    /**
     * 一张订单最多同时留几个进行中的支付链接，更早的在开新链接时关掉（关掉的链接上付的钱照样作数）。
     * 每次开新链接之前都要逐一向通道核实旧链接付没付，不设上限，买家连点几十次就是几十次查单。
     */
    static final int MAX_OPEN_ATTEMPTS = 3;

    /** 「我已支付」最多核对这张单最近几笔还没收到钱的尝试。 */
    static final int SYNC_SCAN_LIMIT = 5;

    /** 单次合并支付最多包含的订单数。 */
    static final int MAX_GROUP_ORDERS = 50;

    /** 单次通道核对扇出的最大并发查单数。 */
    static final int MAX_CONCURRENT_CHANNEL_QUERIES = 5;

    private static final DateTimeFormatter GROUP_TRADE_TIME = DateTimeFormatter.ofPattern("yyMMddHHmmss");

    private final OrderPersistencePort orders;
    private final PaymentAttemptPersistencePort attempts;
    private final PaymentGroupPersistencePort paymentGroups;
    private final CashPaymentSettlement settlement;
    private final RuntimeSettingsProvider runtimeSettings;
    private final MerchantDirectory merchants;
    private final WalletRechargeService rechargeService;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Autowired
    PaymentService(OrderPersistencePort orders, PaymentAttemptPersistencePort attempts,
                   PaymentGroupPersistencePort paymentGroups, CashPaymentSettlement settlement,
                   RuntimeSettingsProvider runtimeSettings, MerchantDirectory merchants,
                   WalletRechargeService rechargeService, PlatformTransactionManager transactionManager) {
        this(orders, attempts, paymentGroups, settlement, runtimeSettings, merchants, rechargeService,
                new TransactionTemplate(transactionManager), Clock.systemUTC());
    }

    PaymentService(OrderPersistencePort orders, PaymentAttemptPersistencePort attempts,
                   PaymentGroupPersistencePort paymentGroups, CashPaymentSettlement settlement,
                   RuntimeSettingsProvider runtimeSettings, MerchantDirectory merchants,
                   WalletRechargeService rechargeService, TransactionOperations transactions, Clock clock) {
        this.orders = orders;
        this.attempts = attempts;
        this.paymentGroups = Objects.requireNonNull(paymentGroups, "paymentGroups");
        this.settlement = settlement;
        this.runtimeSettings = runtimeSettings;
        this.merchants = merchants;
        this.rechargeService = rechargeService;
        this.transactions = transactions;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    PaymentService(OrderPersistencePort orders, PaymentAttemptPersistencePort attempts,
                   CashPaymentSettlement settlement, RuntimeSettingsProvider runtimeSettings,
                   MerchantDirectory merchants, WalletRechargeService rechargeService,
                   TransactionOperations transactions) {
        this(orders, attempts, PaymentGroupPersistencePort.noop(), settlement, runtimeSettings, merchants,
                rechargeService, transactions, Clock.systemUTC());
    }

    /**
     * 核对既有现金支付尝试后，创建新的通道订单号与支付链接。
     *
     * <p>旧链接收到的付款仍经统一落账流程处理；确认已支付或通道核对失败时不创建新链接。
     * 通道查询在事务外执行，新尝试在锁定订单的独立事务内保存。</p>
     */
    public CashPaymentInitiation initiateCash(long buyerId, long orderId, OnlinePaymentChannel channel) {
        return initiateCash(buyerId, orderId, channel, null);
    }

    public CashPaymentInitiation initiateCash(long buyerId, long orderId, OnlinePaymentChannel channel, String returnTarget) {
        requireCashPayable(findOwned(buyerId, orderId));
        EpaySettings settings = runtimeSettings.epay();
        String siteUrl = runtimeSettings.siteUrl();
        // siteUrl 也在内：回调地址必须是绝对地址，缺了它通知永远打不回来
        if (!settings.acceptsNewPayments() || siteUrl.isBlank()) {
            throw new BusinessException(503, "commerce.payment.not_configured", "现金支付暂未配置");
        }
        EpayPaymentForms.requireChannel(settings, channel);
        PaymentReturnTargets.normalizeMobileReturnTarget(returnTarget);
        SyncOutcome sync = syncWithChannel(attempts.findOpenByOrder(orderId), paymentGroups.findOpenByOrder(orderId));
        if (sync.firstFailure() != null && !isOrderConfirmedPaid(sync, orderId)) {
            throw sync.firstFailure();
        }

        OpenedAttempt opened = Objects.requireNonNull(transactions.execute(status -> openAttempt(buyerId, orderId)));
        return new CashPaymentInitiation(toView(opened.order()),
                buildPaymentForm(settings, siteUrl, opened.order(), opened.attempt(), channel, returnTarget), opened.attempt().payNo());
    }

    /**
     * Initiates a single combined Epay cash payment for multiple {@code PENDING_PAYMENT}
     * cash-payable Mall orders owned by {@code buyerId}.
     */
    public BatchCashPaymentInitiation initiateBatchCash(long buyerId, List<Long> orderIds,
                                                        OnlinePaymentChannel channel, String returnTarget) {
        List<Long> validatedIds = validateBatchOrderIds(orderIds);
        Map<Long, ShopOrder> ordersById = new LinkedHashMap<>(validatedIds.size());
        for (ShopOrder order : orders.findAllByIds(validatedIds)) {
            ordersById.put(order.id(), order);
        }
        for (Long orderId : validatedIds) {
            ShopOrder order = ordersById.get(orderId);
            if (order == null || order.buyerUserId() != buyerId) {
                throw orderNotFound();
            }
            requireCashPayable(order);
        }
        EpaySettings settings = runtimeSettings.epay();
        String siteUrl = runtimeSettings.siteUrl();
        if (!settings.acceptsNewPayments() || siteUrl.isBlank()) {
            throw new BusinessException(503, "commerce.payment.not_configured", "现金支付暂未配置");
        }
        EpayPaymentForms.requireChannel(settings, channel);
        PaymentReturnTargets.normalizeMobileReturnTarget(returnTarget);

        Map<String, PaymentAttempt> openAttemptsToCheck = new LinkedHashMap<>();
        for (PaymentAttempt open : attempts.findOpenByOrderIds(validatedIds)) {
            openAttemptsToCheck.putIfAbsent(open.payNo(), open);
        }
        Map<Long, PaymentGroup> openGroupsToCheck = new LinkedHashMap<>();
        for (PaymentGroup openGroup : paymentGroups.findOpenByOrderIds(validatedIds)) {
            openGroupsToCheck.putIfAbsent(openGroup.id(), openGroup);
        }
        SyncOutcome sync = syncWithChannel(
                List.copyOf(openAttemptsToCheck.values()), List.copyOf(openGroupsToCheck.values()));
        if (sync.firstFailure() != null && !areAllOrdersConfirmedPaid(sync, validatedIds)) {
            throw sync.firstFailure();
        }

        OpenedGroup opened = Objects.requireNonNull(
                transactions.execute(status -> openPaymentGroup(buyerId, validatedIds)));
        List<OrderView> orderViews = toViews(opened.orders());
        return new BatchCashPaymentInitiation(
                opened.group().id(),
                opened.group().outTradeNo(),
                opened.group().totalAmount(),
                opened.group().orderIds(),
                orderViews,
                buildGroupPaymentForm(settings, siteUrl, opened.group(), opened.orders(), channel, returnTarget));
    }

    /** Actively queries Epay for a payment group and refreshes all member order statuses. */
    public PaymentGroupSyncResult syncPaymentGroup(long buyerId, long groupId) {
        PaymentGroup group = paymentGroups.findById(groupId)
                .filter(candidate -> candidate.buyerUserId() == buyerId)
                .orElseThrow(PaymentService::paymentGroupNotFound);
        boolean received = false;
        if (!group.hasReceivedMoney()) {
            received = settlement.syncGroupWithChannel(group);
        }
        PaymentGroup latest = received ? paymentGroups.findById(groupId).orElseThrow() : group;
        Map<Long, ShopOrder> ordersById = new LinkedHashMap<>();
        for (ShopOrder order : orders.findAllByIds(latest.orderIds())) {
            ordersById.put(order.id(), order);
        }
        List<ShopOrder> ordered = latest.orderIds().stream()
                .map(ordersById::get)
                .filter(Objects::nonNull)
                .toList();
        List<OrderView> orderViews = toViews(ordered);
        return new PaymentGroupSyncResult(
                latest.id(),
                latest.outTradeNo(),
                latest.status(),
                latest.totalAmount(),
                latest.paidAt(),
                latest.orderIds(),
                orderViews);
    }

    /** Returns only enabled channel identifiers; provider credentials are never part of this view. */
    public List<OnlinePaymentChannel> availableChannels() {
        return runtimeSettings.siteUrl().isBlank() ? List.of() : runtimeSettings.epay().channels();
    }

    /**
     * 校验并分发支付通道通知，使用纯文本 success 或 fail 应答。
     *
     * <p>验签、支付尝试和金额校验通过后，按商户单号路由到订单落账或 {@link WalletRechargeService}。
     * 本入口不打开事务，订单落账由 {@link CashPaymentSettlement} 锁定订单并重新读取支付尝试后执行。</p>
     */
    public String handleNotify(Map<String, String> params) {
        EpaySettings settings = runtimeSettings.epay();
        if (!settings.configured()) {
            log.warn("epay notify rejected reason=not_configured");
            return "fail";
        }
        if (!settings.pid().equals(params.get("pid"))
                || !EpaySigner.verifyMessage(params, settings.platformPublicKey())) {
            log.warn("epay notify rejected reason=invalid_merchant_or_signature");
            return "fail";
        }
        String tradeNo = params.get("trade_no");
        String payNo = params.get("out_trade_no");
        if (payNo == null || !payNo.matches("[A-Za-z0-9._|-]{1,40}")
                || tradeNo == null || !tradeNo.matches("[A-Za-z0-9._|-]{1,64}")) {
            log.warn("epay notify rejected reason=missing_payment_reference");
            return "fail";
        }

        PaymentAttempt attempt = attempts.findByPayNo(payNo).orElse(null);
        if (attempt == null) {
            PaymentGroup group = paymentGroups.findByOutTradeNo(payNo).orElse(null);
            if (group != null) {
                return handleGroupNotify(group, tradeNo, params);
            }
            // 不是订单支付也不是合并支付就是余额充值：按单号路由，共用同一份验签
            return rechargeService.handleVerifiedNotify(params);
        }
        if (!"EPAY".equals(attempt.channel())) return "fail";
        Map<String, Object> raw = new LinkedHashMap<>(params);
        // 金额对不上：留原始报文与计数供对账，但不结算
        if (!EpayPaymentForms.amountMatches(attempt.amount(), params.get("money"))) {
            log.warn("epay notify rejected payNo={} reason=amount_mismatch", attempt.payNo());
            settlement.noteUnsettled(attempt, raw);
            return "fail";
        }
        if (attempt.hasRecordedTrade(tradeNo)) return "success";
        // 收到但暂不结算（比如 TRADE_NOTPAY）：确认收到，等成功通知
        if (!"TRADE_SUCCESS".equals(params.get("trade_status"))) {
            settlement.noteUnsettled(attempt, raw);
            return "success";
        }
        settlement.recordReceived(attempt, tradeNo, raw);
        return "success";
    }

    /**
     * 主动补单：买家点「我已支付」时向渠道查单，已支付就走与通知相同的落账。
     *
     * <p>查的是这张单最近几笔还没收到过钱的尝试，不只是进行中的：即使订单已取消或已用余额付清、
     * 旧链接已关闭，买家仍可能在旧的支付页付了款，这笔钱要记下来等着退。</p>
     *
     * <p>不开事务：查单在事务外进行，落账另开事务。</p>
     */
    public OrderView syncCashPayment(long buyerId, long orderId) {
        ShopOrder order = findOwned(buyerId, orderId);
        SyncOutcome sync = syncWithChannel(
                attempts.findUnpaidByOrder(orderId, SYNC_SCAN_LIMIT),
                paymentGroups.findUnpaidByOrder(orderId, SYNC_SCAN_LIMIT));
        if (!sync.received() && sync.firstFailure() != null) {
            throw sync.firstFailure();
        }
        return toView(sync.received() ? orders.findById(orderId).orElseThrow() : order);
    }

    /**
     * 核对一组待确认的支付尝试与合并支付单：仅 1 笔时直接在当前线程执行；2 笔及以上时并发扇出只读查单
     * （并发上限 {@link #MAX_CONCURRENT_CHANNEL_QUERIES}），单笔查询失败彼此隔离、记录日志并继续完成同批其余查单，
     * 全部完成后按确定顺序串行落账所有已确认收款的尝试与合并支付单，同时保留首笔失败异常供调用方决策。
     */
    private SyncOutcome syncWithChannel(List<PaymentAttempt> openAttempts, List<PaymentGroup> openGroups) {
        int total = openAttempts.size() + openGroups.size();
        if (total == 0) {
            return new SyncOutcome(false, null);
        }
        if (total == 1) {
            boolean received = !openAttempts.isEmpty()
                    ? settlement.syncWithChannel(openAttempts.getFirst())
                    : settlement.syncGroupWithChannel(openGroups.getFirst());
            return new SyncOutcome(received, null);
        }

        List<CompletableFuture<QueryOutcome>> attemptFutures = new ArrayList<>(openAttempts.size());
        List<CompletableFuture<QueryOutcome>> groupFutures = new ArrayList<>(openGroups.size());
        Semaphore permits = new Semaphore(MAX_CONCURRENT_CHANNEL_QUERIES);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                for (PaymentAttempt attempt : openAttempts) {
                    attemptFutures.add(ParallelReads.supply(
                            () -> runBoundedQuery(permits, () -> queryAttemptSafely(attempt)),
                            executor));
                }
                for (PaymentGroup group : openGroups) {
                    groupFutures.add(ParallelReads.supply(
                            () -> runBoundedQuery(permits, () -> queryGroupSafely(group)),
                            executor));
                }
                CompletableFuture<?>[] all = new CompletableFuture<?>[total];
                int index = 0;
                for (CompletableFuture<?> future : attemptFutures) {
                    all[index++] = future;
                }
                for (CompletableFuture<?> future : groupFutures) {
                    all[index++] = future;
                }
                ParallelReads.awaitAll(all);
            } catch (RuntimeException | Error ex) {
                cancelAll(attemptFutures, groupFutures);
                executor.shutdownNow();
                throw ex;
            }
        }

        boolean received = false;
        RuntimeException firstFailure = null;
        for (int i = 0; i < openAttempts.size(); i++) {
            QueryOutcome outcome = attemptFutures.get(i).join();
            if (outcome.failure() != null) {
                if (firstFailure == null) {
                    firstFailure = outcome.failure();
                }
                continue;
            }
            EpayClient.EpayOrderQueryResult result = outcome.result();
            if (result.paid()) {
                settlement.recordReceived(openAttempts.get(i), result.tradeNo(), result.raw());
                received = true;
            }
        }
        for (int i = 0; i < openGroups.size(); i++) {
            QueryOutcome outcome = groupFutures.get(i).join();
            if (outcome.failure() != null) {
                if (firstFailure == null) {
                    firstFailure = outcome.failure();
                }
                continue;
            }
            EpayClient.EpayOrderQueryResult result = outcome.result();
            if (result.paid()) {
                settlement.recordGroupReceived(openGroups.get(i), result.tradeNo(), result.raw());
                received = true;
            }
        }
        return new SyncOutcome(received, firstFailure);
    }

    private QueryOutcome queryAttemptSafely(PaymentAttempt attempt) {
        try {
            return QueryOutcome.succeeded(settlement.queryAttemptWithChannel(attempt));
        } catch (RuntimeException ex) {
            log.warn("epay parallel sync query failed payNo={} message={}", attempt.payNo(), ex.getMessage(), ex);
            return QueryOutcome.failed(ex);
        }
    }

    private QueryOutcome queryGroupSafely(PaymentGroup group) {
        try {
            return QueryOutcome.succeeded(settlement.queryGroupWithChannel(group));
        } catch (RuntimeException ex) {
            log.warn("epay parallel sync group query failed outTradeNo={} message={}",
                    group.outTradeNo(), ex.getMessage(), ex);
            return QueryOutcome.failed(ex);
        }
    }

    private boolean isOrderConfirmedPaid(SyncOutcome sync, long orderId) {
        return sync.received() && orders.findById(orderId).filter(order -> order.paidAt() != null).isPresent();
    }

    private boolean areAllOrdersConfirmedPaid(SyncOutcome sync, List<Long> orderIds) {
        if (!sync.received()) {
            return false;
        }
        long paidCount = orders.findAllByIds(orderIds).stream()
                .filter(order -> order.paidAt() != null)
                .count();
        return paidCount == orderIds.size();
    }

    private static <T> T runBoundedQuery(Semaphore permits, Supplier<T> query) {
        try {
            permits.acquire();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CancellationException("Channel query cancelled while waiting for permit");
        }
        try {
            return query.get();
        } finally {
            permits.release();
        }
    }

    private static void cancelAll(List<CompletableFuture<QueryOutcome>> attemptFutures,
                                  List<CompletableFuture<QueryOutcome>> groupFutures) {
        for (CompletableFuture<?> future : attemptFutures) {
            if (!future.isDone()) {
                future.cancel(true);
            }
        }
        for (CompletableFuture<?> future : groupFutures) {
            if (!future.isDone()) {
                future.cancel(true);
            }
        }
    }

    private String handleGroupNotify(PaymentGroup group, String tradeNo, Map<String, String> params) {
        if (!"EPAY".equals(group.channel())) return "fail";
        Map<String, Object> raw = new LinkedHashMap<>(params);
        if (!EpayPaymentForms.amountMatches(group.totalAmount(), params.get("money"))) {
            log.warn("epay group notify rejected outTradeNo={} reason=amount_mismatch", group.outTradeNo());
            settlement.noteGroupUnsettled(group, raw);
            return "fail";
        }
        if (group.hasRecordedTrade(tradeNo)) return "success";
        if (!"TRADE_SUCCESS".equals(params.get("trade_status"))) {
            settlement.noteGroupUnsettled(group, raw);
            return "success";
        }
        settlement.recordGroupReceived(group, tradeNo, raw);
        return "success";
    }

    private OpenedGroup openPaymentGroup(long buyerId, List<Long> requestedOrderIds) {
        List<Long> sortedIds = requestedOrderIds.stream().sorted(Comparator.naturalOrder()).toList();
        Map<Long, ShopOrder> lockedById = new LinkedHashMap<>(sortedIds.size());
        for (ShopOrder locked : orders.findAllByIdInOrderByIdAscForUpdate(sortedIds)) {
            lockedById.put(locked.id(), locked);
        }
        for (Long orderId : sortedIds) {
            ShopOrder locked = lockedById.get(orderId);
            if (locked == null || locked.buyerUserId() != buyerId) {
                throw orderNotFound();
            }
            requireCashPayable(locked);
        }
        Instant now = clock.instant();
        List<PaymentGroup> openGroups = paymentGroups.findOpenByOrderIds(sortedIds);
        if (!openGroups.isEmpty()) {
            Map<Long, List<PaymentGroup>> openByOrder = new LinkedHashMap<>(sortedIds.size());
            for (PaymentGroup group : openGroups) {
                for (Long memberOrderId : group.orderIds()) {
                    if (lockedById.containsKey(memberOrderId)) {
                        openByOrder.computeIfAbsent(memberOrderId, ignored -> new ArrayList<>()).add(group);
                    }
                }
            }
            Set<Long> crowdedOutIds = new LinkedHashSet<>();
            for (Long orderId : sortedIds) {
                List<PaymentGroup> remaining = openByOrder.getOrDefault(orderId, List.of()).stream()
                        .filter(candidate -> !crowdedOutIds.contains(candidate.id()))
                        .toList();
                for (PaymentGroup crowdedOut : remaining.subList(
                        Math.min(remaining.size(), MAX_OPEN_ATTEMPTS - 1), remaining.size())) {
                    crowdedOutIds.add(crowdedOut.id());
                }
            }
            if (!crowdedOutIds.isEmpty()) {
                paymentGroups.cancelByIds(crowdedOutIds, now);
            }
        }
        List<ShopOrder> ordered = new ArrayList<>(sortedIds.size());
        List<PaymentGroupOrder> shares = new ArrayList<>(sortedIds.size());
        for (Long orderId : sortedIds) {
            ShopOrder order = lockedById.get(orderId);
            ordered.add(order);
            shares.add(new PaymentGroupOrder(order.id(), order.totalAmount()));
        }
        PaymentGroup created = paymentGroups.save(PaymentGroup.create(newGroupOutTradeNo(now), buyerId, shares, now));
        return new OpenedGroup(created, ordered);
    }

    private static List<Long> validateBatchOrderIds(List<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            throw new BusinessException(400, "commerce.payment.order_ids_required", "请选择需要合并支付的订单");
        }
        if (orderIds.size() > MAX_GROUP_ORDERS) {
            throw new BusinessException(400, "commerce.payment.too_many_orders",
                    "单次合并支付最多支持 " + MAX_GROUP_ORDERS + " 笔订单");
        }
        List<Long> distinct = new ArrayList<>(orderIds.size());
        for (Long id : orderIds) {
            if (id == null || id <= 0) {
                throw new BusinessException(400, "commerce.payment.invalid_order_id", "订单编号无效");
            }
            if (distinct.contains(id)) {
                throw new BusinessException(400, "commerce.payment.duplicate_order_ids", "订单列表包含重复订单");
            }
            distinct.add(id);
        }
        return distinct;
    }

    /**
     * 锁住订单、再确认一次仍可付（刚才的核对可能已把它结清），开一笔新的尝试。
     * 先锁订单：与通道落账、取消、积分/余额付款排队，两个并发的发起也在这里排队。
     */
    private OpenedAttempt openAttempt(long buyerId, long orderId) {
        ShopOrder order = orders.findByIdForUpdate(orderId)
                .filter(candidate -> candidate.buyerUserId() == buyerId)
                .orElseThrow(PaymentService::orderNotFound);
        requireCashPayable(order);
        List<PaymentAttempt> open = attempts.findOpenByOrder(orderId);
        for (PaymentAttempt crowdedOut : open.subList(Math.min(open.size(), MAX_OPEN_ATTEMPTS - 1), open.size())) {
            crowdedOut.close();
            attempts.save(crowdedOut);
        }
        PaymentAttempt created = attempts.save(PaymentAttempt.create(newPayNo(order), orderId, order.totalAmount()));
        return new OpenedAttempt(order, created);
    }

    private ShopOrder findOwned(long buyerId, long orderId) {
        return orders.findById(orderId)
                .filter(candidate -> candidate.buyerUserId() == buyerId)
                .orElseThrow(PaymentService::orderNotFound);
    }

    private static void requireCashPayable(ShopOrder order) {
        if (order.paidAt() != null) {
            throw new BusinessException(409, "commerce.order.already_paid", "订单已支付，请勿重复付款");
        }
        if (!order.isPendingPayment()) {
            throw new BusinessException(409, "commerce.order.invalid_transition", "当前状态的订单不能支付");
        }
        order.requirePayableBy(PaymentMethod.CASH);
        if (order.totalAmount() == null || order.totalAmount().signum() <= 0) {
            throw new BusinessException(400, "commerce.order.not_payable_by_cash", "该订单不支持在线现金支付");
        }
    }

    /**
     * 单号 = 订单号 + 8 位随机段。渠道侧 out_trade_no 必须全局唯一：订单号本身唯一，随机段只需
     * 区分同一张单的几次发起；真撞上 uk_payment_attempt_pay_no，事务回滚、买家再点一次即可。
     * 总长 29 位，留在常见易支付实现 32 位的单号上限之内。
     */
    private static String newPayNo(ShopOrder order) {
        return order.orderNo() + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * 20-char group trade number: {@code PG} + {@code yyMMddHHmmss} + 6 hex chars.
     * Fits within Epay's 32-char {@code out_trade_no} limit and guarantees {@code outTradeNo + "-" + orderId}
     * always fits {@code commerce.payment_attempt.pay_no} ({@code varchar(40)}).
     */
    private static String newGroupOutTradeNo(Instant now) {
        String timestamp = GROUP_TRADE_TIME.format(LocalDateTime.ofInstant(now, ZoneOffset.UTC));
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        return "PG" + timestamp + suffix;
    }

    /** 支付表单：订单名取第一行标题（订单可能多行，支付页只需要一个可读的名称）。 */
    private PaymentForm buildPaymentForm(EpaySettings settings, String siteUrl, ShopOrder order,
                               PaymentAttempt attempt, OnlinePaymentChannel channel, String returnTarget) {
        return EpayPaymentForms.build(settings,
                siteUrl + "/api/commerce/payments/epay/notify",
                PaymentReturnTargets.resolveOrderReturnUrl(siteUrl, order.id(), returnTarget),
                attempt.payNo(), truncate(order.lines().getFirst().productTitle(), 100),
                attempt.amount(), channel);
    }

    private PaymentForm buildGroupPaymentForm(EpaySettings settings, String siteUrl, PaymentGroup group,
                                              List<ShopOrder> groupedOrders, OnlinePaymentChannel channel,
                                              String returnTarget) {
        String firstTitle = groupedOrders.getFirst().lines().getFirst().productTitle();
        String subject = groupedOrders.size() == 1
                ? firstTitle
                : firstTitle + " 等" + groupedOrders.size() + "笔订单";
        return EpayPaymentForms.build(settings,
                siteUrl + "/api/commerce/payments/epay/notify",
                PaymentReturnTargets.resolvePaymentGroupReturnUrl(siteUrl, group.id(), returnTarget),
                group.outTradeNo(), truncate(subject, 100),
                group.totalAmount(), channel);
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    /** 不存在与无权访问都是 404：订单归谁不该被枚举出来。 */
    private static BusinessException orderNotFound() {
        return new BusinessException(404, "commerce.order.not_found", "订单不存在");
    }

    private static BusinessException paymentGroupNotFound() {
        return new BusinessException(404, "commerce.payment.group_not_found", "合并支付单不存在");
    }

    private OrderView toView(ShopOrder order) {
        return OrderViews.of(order, merchants.summaryOf(order.merchantId()).orElse(null));
    }

    private List<OrderView> toViews(List<ShopOrder> orderList) {
        if (orderList.isEmpty()) return List.of();
        Set<Long> merchantIds = new LinkedHashSet<>();
        for (ShopOrder order : orderList) {
            merchantIds.add(order.merchantId());
        }
        Map<Long, MerchantSummary> summaries = merchants.summariesOf(merchantIds);
        return orderList.stream()
                .map(order -> OrderViews.of(order, summaries.get(order.merchantId())))
                .toList();
    }

    private record QueryOutcome(EpayClient.EpayOrderQueryResult result, RuntimeException failure) {
        static QueryOutcome succeeded(EpayClient.EpayOrderQueryResult result) {
            return new QueryOutcome(result, null);
        }

        static QueryOutcome failed(RuntimeException failure) {
            return new QueryOutcome(null, failure);
        }
    }

    private record SyncOutcome(boolean received, RuntimeException firstFailure) { }

    private record OpenedAttempt(ShopOrder order, PaymentAttempt attempt) { }

    private record OpenedGroup(PaymentGroup group, List<ShopOrder> orders) { }

    /** 现金支付的发起结果：订单视图 + 支付表单 + 支付单号。 */
    public record CashPaymentInitiation(OrderView order, PaymentForm payment, String payNo) { }

    /** Combined cash payment group initiation result. */
    public record BatchCashPaymentInitiation(long groupId, String outTradeNo, BigDecimal totalAmount,
                                             List<Long> orderIds, List<OrderView> orders, PaymentForm payment) { }

    /** Combined cash payment group sync result. */
    public record PaymentGroupSyncResult(long groupId, String outTradeNo, PaymentGroupStatus status,
                                         BigDecimal totalAmount, Instant paidAt,
                                         List<Long> orderIds, List<OrderView> orders) { }
}
