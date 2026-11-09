package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.order.application.OrderViews;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderStoragePort;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptStoragePort;
import com.eypasoft.euframe.commerce.payment.domain.EpaySigner;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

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

    private final OrderStoragePort orders;
    private final PaymentAttemptStoragePort attempts;
    private final CashPaymentSettlement settlement;
    private final RuntimeSettingsProvider runtimeSettings;
    private final MerchantDirectory merchants;
    private final WalletRechargeService rechargeService;
    private final TransactionOperations transactions;

    @Autowired
    PaymentService(OrderStoragePort orders, PaymentAttemptStoragePort attempts,
                   CashPaymentSettlement settlement, RuntimeSettingsProvider runtimeSettings,
                   MerchantDirectory merchants, WalletRechargeService rechargeService,
                   PlatformTransactionManager transactionManager) {
        this(orders, attempts, settlement, runtimeSettings, merchants, rechargeService,
                new TransactionTemplate(transactionManager));
    }

    PaymentService(OrderStoragePort orders, PaymentAttemptStoragePort attempts,
                   CashPaymentSettlement settlement, RuntimeSettingsProvider runtimeSettings,
                   MerchantDirectory merchants, WalletRechargeService rechargeService,
                   TransactionOperations transactions) {
        this.orders = orders;
        this.attempts = attempts;
        this.settlement = settlement;
        this.runtimeSettings = runtimeSettings;
        this.merchants = merchants;
        this.rechargeService = rechargeService;
        this.transactions = transactions;
    }

    /**
     * 发起现金支付：开一个新的支付链接（新的 out_trade_no），返回跳转 URL。
     *
     * <p>每次都换单号：易支付的下单接口同一个 out_trade_no 只收一次，复用旧单号，买家第二次点
     * 「去支付」就会被通道拒绝。旧链接不作废——买家可能扫了旧码还没付完（扫码、返回、又点一次支付，
     * 最后在第一个码上付了款），那笔钱照样结清订单；先到的那笔胜出，其余随即关闭。</p>
     *
     * <p>开新链接之前先向通道核实旧链接：付了、只是通知还没到，就照通知同样落账，不再开新链接——
     * 否则买家会为同一张单付两次钱。通道查不到（502）同样不开。</p>
     *
     * <p>方法本身不开事务：查单是网络请求，不能占着数据库连接；开链接那一步另开事务、先锁订单。</p>
     */
    public CashPaymentInitiation initiateCash(long buyerId, long orderId) {
        requireCashPayable(findOwned(buyerId, orderId));
        EpaySettings settings = runtimeSettings.epay();
        String siteUrl = runtimeSettings.siteUrl();
        // siteUrl 也在内：回调地址必须是绝对地址，缺了它通知永远打不回来
        if (!settings.configured() || siteUrl.isBlank()) {
            throw new BusinessException(503, "commerce.payment.not_configured", "现金支付暂未配置");
        }
        for (PaymentAttempt open : attempts.findOpenByOrder(orderId)) {
            settlement.syncWithChannel(open);
        }

        OpenedAttempt opened = Objects.requireNonNull(transactions.execute(status -> openAttempt(buyerId, orderId)));
        return new CashPaymentInitiation(toView(opened.order()),
                buildPayUrl(settings, siteUrl, opened.order(), opened.attempt()), opened.attempt().payNo());
    }

    /**
     * 异步通知。返回值是给渠道的应答：{@code success} 停止重发，{@code fail} 让它继续。
     *
     * <p>验签失败、尝试不存在、金额不符都不结算并回 fail——这些都不是「已收到但暂不结算」，
     * 而是「这条通知不可信」。</p>
     *
     * <p>同一个 notify 入口服务两种单：按 out_trade_no 先查订单支付尝试，
     * 查不到再路由给余额充值（{@link WalletRechargeService}）——两边共用验签，
     * 充值分支收到的必然是验签通过的报文。</p>
     *
     * <p>方法本身不开事务：落账要先锁订单、再重新读尝试（见 {@link CashPaymentSettlement}），
     * 在这里先开了事务，读到的尝试就会一直是锁之前的那一份。</p>
     */
    public String handleNotify(Map<String, String> params) {
        EpaySettings settings = runtimeSettings.epay();
        if (!settings.configured()) {
            log.warn("epay notify rejected reason=not_configured");
            return "fail";
        }
        if (!settings.pid().equals(params.get("pid"))
                || !EpaySigner.verify(params, params.get("sign"), settings.key())) {
            log.warn("epay notify rejected reason=invalid_merchant_or_signature");
            return "fail";
        }
        String tradeNo = params.get("trade_no");
        if (params.get("out_trade_no") == null || tradeNo == null || tradeNo.isBlank()) {
            log.warn("epay notify rejected reason=missing_payment_reference");
            return "fail";
        }

        PaymentAttempt attempt = attempts.findByPayNo(params.get("out_trade_no")).orElse(null);
        if (attempt == null) {
            // 不是订单支付就是余额充值：按单号路由，两边共用同一份验签
            return rechargeService.handleVerifiedNotify(params);
        }
        if (!"EPAY".equals(attempt.channel())) return "fail";
        // 重复通知幂等：渠道重发是常态，这笔流水记过就直接确认
        if (attempt.hasRecordedTrade(tradeNo)) return "success";

        Map<String, Object> raw = new LinkedHashMap<>(params);
        // 金额对不上：留原始报文与计数供对账，但不结算
        if (!EpayPayUrls.amountMatches(attempt.amount(), params.get("money"))) {
            log.warn("epay notify rejected payNo={} reason=amount_mismatch", attempt.payNo());
            settlement.noteUnsettled(attempt, raw);
            return "fail";
        }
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
        boolean received = false;
        for (PaymentAttempt attempt : attempts.findUnpaidByOrder(orderId, SYNC_SCAN_LIMIT)) {
            received |= settlement.syncWithChannel(attempt);
        }
        return toView(received ? orders.findById(orderId).orElseThrow() : order);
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
    }

    /**
     * 单号 = 订单号 + 8 位随机段。渠道侧 out_trade_no 必须全局唯一：订单号本身唯一，随机段只需
     * 区分同一张单的几次发起；真撞上 uk_payment_attempt_pay_no，事务回滚、买家再点一次即可。
     * 总长 29 位，留在常见易支付实现 32 位的单号上限之内。
     */
    private static String newPayNo(ShopOrder order) {
        return order.orderNo() + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** 跳转 URL：订单名取第一行标题（订单可能多行，支付页只需要一个可读的名称）。 */
    private String buildPayUrl(EpaySettings settings, String siteUrl, ShopOrder order,
                               PaymentAttempt attempt) {
        return EpayPayUrls.buildPayUrl(settings,
                siteUrl + "/api/commerce/payments/epay/notify",
                siteUrl + "/market/pay/result?orderId=" + order.id(),
                attempt.payNo(), truncate(order.lines().getFirst().productTitle(), 100),
                attempt.amount());
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    /** 不存在与无权访问都是 404：订单归谁不该被枚举出来。 */
    private static BusinessException orderNotFound() {
        return new BusinessException(404, "commerce.order.not_found", "订单不存在");
    }

    private OrderView toView(ShopOrder order) {
        return OrderViews.of(order, merchants.summaryOf(order.merchantId()).orElse(null));
    }

    private record OpenedAttempt(ShopOrder order, PaymentAttempt attempt) { }

    /** 现金支付的发起结果：订单视图 + 跳转 URL + 支付单号。 */
    public record CashPaymentInitiation(OrderView order, String payUrl, String payNo) { }
}
