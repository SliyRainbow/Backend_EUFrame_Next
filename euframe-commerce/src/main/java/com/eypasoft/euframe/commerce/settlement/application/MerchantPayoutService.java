package com.eypasoft.euframe.commerce.settlement.application;

import com.eypasoft.euframe.commerce.domain.PayoutMethod;
import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantStoragePort;
import com.eypasoft.euframe.commerce.settlement.application.port.out.PayoutStoragePort;
import com.eypasoft.euframe.commerce.settlement.application.port.out.SettlementStoragePort;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantFunds;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantWithdrawal;
import com.eypasoft.euframe.commerce.settlement.domain.PayoutAccount;
import com.eypasoft.euframe.commerce.settlement.domain.SealedPayoutAccount;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.UUID;

/**
 * 店主管理收款账户与提现。
 *
 * <p>可提现 = 累计结算所得 − 待打款与已打款的提现（{@link MerchantFunds#availableAmount}）。申请提现先锁店铺行：
 * 同一家店的两次申请排队，后到的那次看到的已经是扣掉前一笔之后的余额；一家店同时至多一笔待处理
 * （{@code uk_merchant_withdrawal_pending} 兜底）。平台开始打款之后店主不能撤回（见 {@link MerchantWithdrawal}）。</p>
 *
 * <p>关闭、暂停的店也能提现：结算到手的钱是店铺挣的，平台处置店铺不等于没收它；要拦就由平台驳回那一笔。</p>
 */
@Service
public class MerchantPayoutService {

    private static final DateTimeFormatter NUMBER_TIME =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private final PayoutStoragePort payouts;
    private final SettlementStoragePort settlements;
    private final MerchantStoragePort merchants;
    private final MerchantWorkspaceService workspace;
    private final PayoutAccountSealer sealer;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Clock clock;

    @Autowired
    MerchantPayoutService(PayoutStoragePort payouts, SettlementStoragePort settlements, MerchantStoragePort merchants,
                          MerchantWorkspaceService workspace, PayoutAccountSealer sealer,
                          RuntimeSettingsProvider runtimeSettings) {
        this(payouts, settlements, merchants, workspace, sealer, runtimeSettings, Clock.systemUTC());
    }

    MerchantPayoutService(PayoutStoragePort payouts, SettlementStoragePort settlements, MerchantStoragePort merchants,
                          MerchantWorkspaceService workspace, PayoutAccountSealer sealer,
                          RuntimeSettingsProvider runtimeSettings, Clock clock) {
        this.payouts = payouts;
        this.settlements = settlements;
        this.merchants = merchants;
        this.workspace = workspace;
        this.sealer = sealer;
        this.runtimeSettings = runtimeSettings;
        this.clock = clock;
    }

    /** 本店的收款账户（户名只露第一个字、账号只露后四位）；还没设时为空。 */
    @Transactional(readOnly = true)
    public Optional<PayoutAccountView> account(long userId) {
        long merchantId = workspace.requireMerchant(userId).id();
        return payouts.findAccount(merchantId).map(sealed -> PayoutAccountView.of(sealed,
                sealer.maskedHolderOf(merchantId, sealed)));
    }

    /** 整份替换。已经申请了的提现不受影响：它存的是申请那一刻的账户。 */
    @Transactional
    public PayoutAccountView saveAccount(long userId, PayoutAccount account) {
        long merchantId = workspace.requireMerchant(userId).id();
        SealedPayoutAccount saved = payouts.saveAccount(merchantId, sealer.seal(merchantId, account));
        return PayoutAccountView.of(saved, PayoutAccount.maskHolder(account.holderName()));
    }

    /**
     * 申请提现：不低于站点设的下限，不超过可提现，同时只能有一笔待处理，且得先设好收款账户。
     */
    @Transactional
    public WithdrawalView requestWithdrawal(long userId, BigDecimal amount) {
        long merchantId = workspace.requireMerchant(userId).id();
        // 先锁店铺行：同一家店的申请排队，余额按排在前面的那笔扣过之后再算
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

    /** 撤回平台还没开始打款的提现，钱回到可提现。锁住这一笔再判断，与平台认领排队。 */
    @Transactional
    public WithdrawalView cancelWithdrawal(long userId, long withdrawalId) {
        long merchantId = workspace.requireMerchant(userId).id();
        MerchantWithdrawal withdrawal = payouts.findWithdrawalForUpdate(withdrawalId)
                .filter(candidate -> candidate.merchantId() == merchantId)
                .orElseThrow(() -> new BusinessException(404, "commerce.withdrawal.not_found", "提现记录不存在"));
        withdrawal.cancel(clock.instant());
        return WithdrawalView.of(payouts.save(withdrawal));
    }

    /** 提现规则（单笔下限，站点设置），申请之前给店主看。 */
    @Transactional(readOnly = true)
    public WithdrawalPolicy policy(long userId) {
        workspace.requireMerchant(userId);
        return new WithdrawalPolicy(runtimeSettings.minWithdrawAmount());
    }

    /** 本店的提现，新的在前。 */
    @Transactional(readOnly = true)
    public PageResult<WithdrawalView> withdrawals(long userId, PageWindow window) {
        long merchantId = workspace.requireMerchant(userId).id();
        return payouts.findWithdrawalsByMerchant(merchantId, window).map(WithdrawalView::of);
    }

    /** 店铺的钱：结算所得、提现中、已提现（可提现由它们算出），与结算概况同一个口径。 */
    private MerchantFunds fundsOf(long merchantId) {
        PayoutStoragePort.WithdrawalTotals withdrawals = payouts.withdrawalTotalsOf(merchantId);
        return new MerchantFunds(settlements.settledTotalsOf(merchantId).netAmount(), withdrawals.withdrawing(),
                withdrawals.paid());
    }

    /** 提现单号 = WD + 秒级时间（UTC）+ 8 位随机段。 */
    private static String nextWithdrawalNo(Instant now) {
        return "WD" + NUMBER_TIME.format(now) + UUID.randomUUID().toString().substring(0, 8);
    }

    /** 提现规则：单笔不少于 minAmount 元。 */
    public record WithdrawalPolicy(BigDecimal minAmount) { }

    /**
     * 店主看到的收款账户。
     *
     * @param holderName  户名，只露第一个字
     * @param accountMask 账号，只露后四位
     */
    public record PayoutAccountView(PayoutMethod method, String holderName, String accountMask, String bankName) {
        static PayoutAccountView of(SealedPayoutAccount sealed, String maskedHolder) {
            return new PayoutAccountView(sealed.method(), maskedHolder, sealed.accountMask(), sealed.bankName());
        }
    }

    /**
     * 店主看到的一笔提现。收款账户只露打码后的账号。
     *
     * @param processingAt 平台开始打款的时刻（此后不能撤回）；没开始为 null
     * @param closedAt     打款、驳回或撤回的时刻；还没办结为 null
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
