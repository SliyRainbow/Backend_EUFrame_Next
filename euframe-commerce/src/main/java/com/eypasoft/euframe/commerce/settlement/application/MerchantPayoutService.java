package com.eypasoft.euframe.commerce.settlement.application;

import com.eypasoft.euframe.commerce.domain.PayoutMethod;
import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.settlement.application.port.out.PayoutPersistencePort;
import com.eypasoft.euframe.commerce.settlement.application.port.out.SettlementPersistencePort;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantFunds;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantWithdrawal;
import com.eypasoft.euframe.commerce.settlement.domain.PayoutAccount;
import com.eypasoft.euframe.commerce.settlement.domain.SealedPayoutAccount;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.user.api.AccountPasswordVerifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * 商户收款账户与结算提现应用服务。
 *
 * <p>可提现余额定义为「累计已结算净额 − 处理中与已打款提现总额」（{@link MerchantFunds#availableAmount}）。
 * 申请提现前对店铺行加悲观锁排队，并通过唯一部分索引 {@code uk_merchant_withdrawal_pending} 保证单店铺同时至多一笔待处理提现；
 * 绑定或修改收款账户要求在事务外先通过当前账号登录密码二次核身，防止外部访问令牌泄露导致资金被篡改提走。</p>
 *
 * <p>处于暂停或关闭状态的店铺仍允许提取已结算历史货款；如需冻结出金，由平台管理员在提现审核阶段显式驳回。</p>
 */
@Service
public class MerchantPayoutService {

    private static final DateTimeFormatter NUMBER_TIME =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private final PayoutPersistencePort payouts;
    private final SettlementPersistencePort settlements;
    private final MerchantPersistencePort merchants;
    private final MerchantWorkspaceService workspace;
    private final PayoutAccountSealer sealer;
    private final RuntimeSettingsProvider runtimeSettings;
    private final AccountPasswordVerifier passwordVerifier;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Autowired
    MerchantPayoutService(PayoutPersistencePort payouts, SettlementPersistencePort settlements, MerchantPersistencePort merchants,
                          MerchantWorkspaceService workspace, PayoutAccountSealer sealer,
                          RuntimeSettingsProvider runtimeSettings, AccountPasswordVerifier passwordVerifier,
                          TransactionOperations transactions) {
        this(payouts, settlements, merchants, workspace, sealer, runtimeSettings, passwordVerifier, transactions,
                Clock.systemUTC());
    }

    MerchantPayoutService(PayoutPersistencePort payouts, SettlementPersistencePort settlements, MerchantPersistencePort merchants,
                          MerchantWorkspaceService workspace, PayoutAccountSealer sealer,
                          RuntimeSettingsProvider runtimeSettings, AccountPasswordVerifier passwordVerifier,
                          TransactionOperations transactions, Clock clock) {
        this.payouts = payouts;
        this.settlements = settlements;
        this.merchants = merchants;
        this.workspace = workspace;
        this.sealer = sealer;
        this.runtimeSettings = runtimeSettings;
        this.passwordVerifier = Objects.requireNonNull(passwordVerifier, "passwordVerifier");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = clock;
    }

    /** 查询当前商户已绑定的脱敏收款账户（户名仅保留首字、账号仅保留末四位）；未绑定时返回空。 */
    @Transactional(readOnly = true)
    public Optional<PayoutAccountView> account(long userId) {
        long merchantId = workspace.requireMerchant(userId).id();
        return payouts.findAccount(merchantId).map(sealed -> PayoutAccountView.of(sealed,
                sealer.maskedHolderOf(merchantId, sealed)));
    }

    /**
     * 经当前登录密码二次核身后保存或替换店铺收款账户。
     *
     * <p>密码哈希校验在事务外完成以避免长耗时加密计算占用数据库连接；已提交的历史提现单持有申请时刻的账户快照，不受后续变更影响。</p>
     */
    public PayoutAccountView saveAccount(long userId, PayoutAccount account, String currentPassword) {
        long merchantId = workspace.requireMerchant(userId).id();
        passwordVerifier.verifyCurrentPassword(userId, currentPassword);
        SealedPayoutAccount sealedPayload = sealer.seal(merchantId, account);
        SealedPayoutAccount saved = Objects.requireNonNull(
                transactions.execute(status -> payouts.saveAccount(merchantId, sealedPayload)),
                "payout account transaction returned null");
        return PayoutAccountView.of(saved, PayoutAccount.maskHolder(account.holderName()));
    }

    /** 提交提现申请：校验站点单笔最低限额、无在途待处理提现单以及可用结算余额。 */
    @Transactional
    public WithdrawalView requestWithdrawal(long userId, BigDecimal amount) {
        long merchantId = workspace.requireMerchant(userId).id();
        merchants.findByIdForUpdate(merchantId).orElseThrow();
        SealedPayoutAccount account = payouts.findAccount(merchantId).orElseThrow(() ->
                new BusinessException(409, "commerce.withdrawal.account_missing", "请先设置收款账户"));
        BigDecimal minimum = runtimeSettings.minWithdrawAmount();
        if (amount != null && amount.compareTo(minimum) < 0) {
            throw new BusinessException(400, "commerce.withdrawal.below_minimum",
                    "单笔提现不能少于 " + minimum.stripTrailingZeros().toPlainString() + " 元");
        }
        MerchantFunds funds = fundsOf(merchantId);
        if (funds.withdrawingAmount().signum() > 0) {
            throw new BusinessException(409, "commerce.withdrawal.pending_exists", "已有一笔提现在等平台处理，处理完再申请");
        }
        if (amount != null && amount.compareTo(funds.availableAmount()) > 0) {
            throw new BusinessException(409, "commerce.withdrawal.insufficient",
                    "可提现金额不足（当前可提现 " + funds.availableAmount().toPlainString() + " 元）");
        }
        Instant now = clock.instant();
        MerchantWithdrawal withdrawal = MerchantWithdrawal.request(nextWithdrawalNo(now), merchantId, amount, account,
                userId, now);
        return WithdrawalView.of(payouts.save(withdrawal));
    }

    /** 撤回平台尚未认领打款的提现申请并释放占用额度；加行锁与后台打款认领互斥。 */
    @Transactional
    public WithdrawalView cancelWithdrawal(long userId, long withdrawalId) {
        long merchantId = workspace.requireMerchant(userId).id();
        MerchantWithdrawal withdrawal = payouts.findWithdrawalForUpdate(withdrawalId)
                .filter(candidate -> candidate.merchantId() == merchantId)
                .orElseThrow(() -> new BusinessException(404, "commerce.withdrawal.not_found", "提现记录不存在"));
        withdrawal.cancel(clock.instant());
        return WithdrawalView.of(payouts.save(withdrawal));
    }

    /** 查询当前站点生效的提现门槛规则。 */
    @Transactional(readOnly = true)
    public WithdrawalPolicy policy(long userId) {
        workspace.requireMerchant(userId);
        return new WithdrawalPolicy(runtimeSettings.minWithdrawAmount());
    }

    /** 分页查询本店提现申请记录（按申请时间倒序）。 */
    @Transactional(readOnly = true)
    public PageResult<WithdrawalView> withdrawals(long userId, PageWindow window) {
        long merchantId = workspace.requireMerchant(userId).id();
        return payouts.findWithdrawalsByMerchant(merchantId, window).map(WithdrawalView::of);
    }

    /** 汇总店铺已结算净额、提现中金额与已打款金额，口径与结算概览一致。 */
    private MerchantFunds fundsOf(long merchantId) {
        PayoutPersistencePort.WithdrawalTotals withdrawals = payouts.withdrawalTotalsOf(merchantId);
        return new MerchantFunds(settlements.settledTotalsOf(merchantId).netAmount(), withdrawals.withdrawing(),
                withdrawals.paid());
    }

    /** 生成提现业务单号（{@code WD + UTC 秒级时间戳 + 8 位随机后缀}）。 */
    private static String nextWithdrawalNo(Instant now) {
        return "WD" + NUMBER_TIME.format(now) + UUID.randomUUID().toString().substring(0, 8);
    }

    /** 站点提现门槛策略（单笔最低金额，单位：元）。 */
    public record WithdrawalPolicy(BigDecimal minAmount) { }

    /**
     * 面向商户端展示的脱敏收款账户视图。
     *
     * @param holderName  脱敏收款人姓名（仅保留首字符）
     * @param accountMask 脱敏收款账号（仅保留末四位）
     */
    public record PayoutAccountView(PayoutMethod method, String holderName, String accountMask, String bankName) {
        static PayoutAccountView of(SealedPayoutAccount sealed, String maskedHolder) {
            return new PayoutAccountView(sealed.method(), maskedHolder, sealed.accountMask(), sealed.bankName());
        }
    }

    /**
     * 面向商户端展示的提现单明细视图。
     *
     * @param processingAt 平台认领开始打款的时间戳（非空后不可撤回）
     * @param closedAt     打款完成、驳回或主动撤回的时间戳
     */
    public record WithdrawalView(long id, String withdrawalNo, BigDecimal amount, WithdrawalStatus status,
                                 PayoutMethod payoutMethod, String accountMask, String bankName, Instant requestedAt,
                                 Instant processingAt, Instant closedAt, String paymentReference,
                                 String rejectReason) {
        static WithdrawalView of(MerchantWithdrawal withdrawal) {
            SealedPayoutAccount payout = withdrawal.payout();
            return new WithdrawalView(withdrawal.id(), withdrawal.withdrawalNo(), withdrawal.amount(),
                    withdrawal.status(), payout.method(), payout.accountMask(), payout.bankName(),
                    withdrawal.requestedAt(), withdrawal.processingAt(), withdrawal.closedAt(),
                    withdrawal.paymentReference(), withdrawal.rejectReason());
        }
    }
}
