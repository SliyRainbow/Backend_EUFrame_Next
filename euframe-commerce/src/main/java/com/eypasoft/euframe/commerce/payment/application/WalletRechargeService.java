package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.common.model.OnlinePaymentChannel;
import com.eypasoft.euframe.common.model.WalletRechargeAmount;

import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient;
import com.eypasoft.euframe.commerce.payment.application.port.out.WalletRechargePersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.WalletRecharge;
import com.eypasoft.euframe.commerce.payment.domain.WalletRechargeStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import com.eypasoft.euframe.user.api.WalletPayment;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 余额充值编排：发起（易支付跳转）、异步通知入账、主动补单。
 *
 * <p>充值是支付事实，归本模块；钱包记账经 user-contract 的 {@link WalletPayment}
 * 结算——commerce 不直接写钱包。幂等键是充值单号：渠道重发通知、买家重复点
 * 「我已支付」，都不会重复入账。</p>
 */
@Service
public class WalletRechargeService {

    private static final Logger log = LoggerFactory.getLogger(WalletRechargeService.class);
    private static final DateTimeFormatter PAY_NO_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final WalletRechargePersistencePort recharges;
    private final EpayClient epayClient;
    private final WalletPayment walletPayment;
    private final RuntimeSettingsProvider runtimeSettings;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Autowired
    public WalletRechargeService(WalletRechargePersistencePort recharges, EpayClient epayClient,
                                 WalletPayment walletPayment, RuntimeSettingsProvider runtimeSettings,
                                 PlatformTransactionManager transactionManager) {
        this(recharges, epayClient, walletPayment, runtimeSettings, new TransactionTemplate(transactionManager),
                Clock.systemUTC());
    }

    WalletRechargeService(WalletRechargePersistencePort recharges, EpayClient epayClient,
                          WalletPayment walletPayment, RuntimeSettingsProvider runtimeSettings,
                          TransactionOperations transactions, Clock clock) {
        this.recharges = recharges;
        this.epayClient = epayClient;
        this.walletPayment = walletPayment;
        this.runtimeSettings = runtimeSettings;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** 发起充值：建充值单，返回签名表单。 */
    @Transactional
    public RechargeInitiation initiate(long userId, BigDecimal amount, OnlinePaymentChannel channel) {
        return initiate(userId, amount, channel, null);
    }

    /** 发起充值：建充值单，返回签名表单（支持移动端白名单回跳地址）。 */
    @Transactional
    public RechargeInitiation initiate(long userId, BigDecimal amount, OnlinePaymentChannel channel, String returnTarget) {
        if (!WalletRechargeAmount.isPositiveCentAmount(amount)) {
            throw new BusinessException(400, "commerce.payment.invalid_amount", "充值金额必须是大于 0 的两位小数金额");
        }
        if (amount.compareTo(WalletRechargeAmount.MAXIMUM) > 0) {
            throw new BusinessException(400, "commerce.payment.amount_too_large",
                    "单笔充值不能超过 " + WalletRechargeAmount.MAXIMUM.toPlainString() + " 元");
        }
        EpaySettings settings = runtimeSettings.epay();
        String siteUrl = runtimeSettings.siteUrl();
        // siteUrl 也在内：回调地址必须是绝对地址，缺了它通知永远打不回来
        if (!settings.acceptsNewPayments() || siteUrl.isBlank()) {
            throw new BusinessException(503, "commerce.payment.not_configured", "充值暂未配置");
        }

        EpayPaymentForms.requireChannel(settings, channel);
        PaymentReturnTargets.normalizeMobileReturnTarget(returnTarget);
        WalletRecharge recharge = createRecharge(userId, amount.setScale(2, RoundingMode.UNNECESSARY));
        PaymentForm payment = EpayPaymentForms.build(settings,
                siteUrl + "/api/commerce/payments/epay/notify",
                // 单个参数即可定位充值；避免网关对嵌套回跳 URL 中的 & 再做 HTML 转义。
                PaymentReturnTargets.resolveRechargeReturnUrl(siteUrl, recharge.payNo(), returnTarget),
                recharge.payNo(), "账户充值", recharge.amount(), channel);
        return new RechargeInitiation(recharge.payNo(), payment, recharge.amount(), null);
    }

    /**
     * 异步通知的充值分支。<strong>调用方（{@link PaymentService#handleNotify}）已验签</strong>——
     * 路由到这里的通知签名必然合法，本方法只做归属、金额与状态判断。
     */
    @Transactional
    public String handleVerifiedNotify(Map<String, String> params) {
        WalletRecharge recharge = recharges.findByPayNoForUpdate(params.get("out_trade_no")).orElse(null);
        if (recharge == null) {
            log.warn("epay notify rejected reason=unknown_payment");
            return "fail";
        }
        if (!"EPAY".equals(recharge.channel()) || recharge.status() == WalletRechargeStatus.REFUNDED
                || recharge.status() == WalletRechargeStatus.CLOSED) return "fail";
        if (!EpayPaymentForms.amountMatches(recharge.amount(), params.get("money"))) {
            log.warn("epay recharge notify rejected payNo={} reason=amount_mismatch", recharge.payNo());
            if (!recharge.isPaid()) {
                recharge.recordNotify(new LinkedHashMap<>(params));
                recharges.save(recharge);
            }
            return "fail";
        }
        if (recharge.isPaid()) {
            // 渠道重发是常态，记过的流水直接确认。同一单号的另一笔成功流水是第二笔钱（个别易支付实现
            // 允许同一 out_trade_no 重复下单）：充值单只记得下一笔，告警后由人工按流水号退回
            if ("TRADE_SUCCESS".equals(params.get("trade_status"))
                    && !params.get("trade_no").equals(recharge.channelTradeNo())
                    && recharges.recordAdditionalReceipt(recharge.id(), params.get("trade_no"))) {
                log.error("epay recharge received twice payNo={} recordedTradeNo={} tradeNo={}",
                        recharge.payNo(), recharge.channelTradeNo(), params.get("trade_no"));
            }
            return "success";
        }
        if (!"TRADE_SUCCESS".equals(params.get("trade_status"))) {
            recharge.recordNotify(new LinkedHashMap<>(params));
            recharges.save(recharge);
            return "success";
        }
        settleRecharge(recharge, params.get("trade_no"), new LinkedHashMap<>(params));
        log.info("epay recharge applying credit payNo={} source=NOTIFY", recharge.payNo());
        return "success";
    }

    /**
     * 主动补单：买家在钱包页点「我已充值」时向渠道查单，已支付则入账。
     * 与订单补单同理：通知打不到本机/通知丢失时的兜底。
     *
     * <p>不开事务：查单是一次最长 10 秒的网络请求，在事务外进行，查到已付才另开事务入账。</p>
     */
    public WalletRecharge syncRecharge(long userId, String payNo) {
        WalletRecharge recharge = recharges.findByPayNo(payNo)
                // 充值单归谁不该被枚举出来：他人的单号是 404，不是 403
                .filter(candidate -> candidate.userId() == userId)
                .orElseThrow(() -> new BusinessException(404, "commerce.payment.recharge_not_found", "充值单不存在"));
        if (recharge.status() != WalletRechargeStatus.CREATED) return recharge;
        if (!"EPAY".equals(recharge.channel())) {
            throw new BusinessException(409, "commerce.payment.channel_unavailable", "该笔充值的支付通道尚未接入查单");
        }
        EpaySettings settings = runtimeSettings.epay();
        if (!settings.configured()) {
            throw new BusinessException(503, "commerce.payment.not_configured", "充值暂未配置");
        }

        EpayClient.EpayOrderQueryResult result = epayClient.queryOrder(settings, payNo);
        if (!result.paid()) return recharge;
        if (!EpayPaymentForms.amountMatches(recharge.amount(), Objects.toString(result.raw().get("money"), null))) {
            log.warn("epay recharge sync rejected payNo={} reason=amount_mismatch", recharge.payNo());
            throw new BusinessException(502, "commerce.payment.query_failed", "充值金额校验失败，请联系客服核实");
        }
        return transactions.execute(status -> {
            // 事务里重读：查单期间通知可能已经把这笔入了账
            WalletRecharge current = recharges.findByPayNoForUpdate(payNo).orElseThrow();
            if (current.status() == WalletRechargeStatus.CREATED) {
                settleRecharge(current, result.tradeNo(), result.raw());
                log.info("epay recharge applying credit payNo={} source=QUERY", current.payNo());
            }
            return recharges.findByPayNo(payNo).orElseThrow();
        });
    }

    /**
     * 结算：markPaid + 钱包入账，必须在同一个事务里。幂等键是充值单号——
     * 重复通知/补单走到这里时 creditBalance 已入账过，直接回放不重复记。
     */
    private void settleRecharge(WalletRecharge recharge, String tradeNo, Map<String, Object> raw) {
        recharge.markPaid(tradeNo, raw, clock.instant());
        recharges.save(recharge);
        walletPayment.creditBalance(recharge.userId(), recharge.amount(), "WALLET_RECHARGE",
                recharge.payNo(), "账户充值 " + recharge.payNo());
    }

    /**
     * 单号 = R + 秒级时间 + 8 位随机段。R 前缀让它与订单支付的单号在同一 out_trade_no 命名空间里一眼可辨。
     * 真撞上 uk_wallet_recharge_pay_no，事务回滚、买家再点一次即可——在同一事务里重试没有用，
     * PostgreSQL 在约束冲突之后整个事务都已作废。
     */
    private WalletRecharge createRecharge(long userId, BigDecimal amount) {
        String payNo = "R" + PAY_NO_TIME.format(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                + UUID.randomUUID().toString().substring(0, 8);
        return recharges.save(WalletRecharge.create(payNo, userId, amount));
    }

    /** 充值的发起结果。 */
    public record RechargeInitiation(String payNo, PaymentForm payment, BigDecimal amount, String launchUrl) {
        public RechargeInitiation(String payNo, PaymentForm payment, BigDecimal amount) {
            this(payNo, payment, amount, null);
        }

        public RechargeInitiation withLaunchUrl(String launchUrl) {
            return new RechargeInitiation(payNo, payment, amount, launchUrl);
        }
    }
}
