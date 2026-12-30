package com.eypasoft.euframe.commerce.settlement.application;

import com.eypasoft.euframe.commerce.application.port.in.ManageMerchantPayoutsUseCase;
import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.settlement.application.MerchantSettlementService.SettlementSummary;
import com.eypasoft.euframe.commerce.settlement.application.port.out.PayoutPersistencePort;
import com.eypasoft.euframe.commerce.settlement.application.port.out.WithdrawalNotificationPort.Event;
import com.eypasoft.euframe.commerce.settlement.application.port.out.WithdrawalNotificationPort.WithdrawalNotice;
import com.eypasoft.euframe.commerce.settlement.application.port.out.WithdrawalNotificationPort;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantWithdrawal;
import com.eypasoft.euframe.commerce.settlement.domain.PayoutAccount;
import com.eypasoft.euframe.commerce.settlement.domain.SealedPayoutAccount;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;

/**
 * 平台给店铺打款（{@link ManageMerchantPayoutsUseCase}）。打款本身在系统外人工完成，这里认领、登记结论。
 *
 * <p>收款账户的明文只在 {@link #startPayout} 里解开，且每次都记日志；列表与详情里一律是打码后的账号。
 * 改状态的操作都先锁住那一笔（与店主撤回排队）。打款与驳回都通知申请提现的店主（主事务提交后投递）。</p>
 */
@Service
public class PayoutAdministrationService implements ManageMerchantPayoutsUseCase {

    private static final Logger log = LoggerFactory.getLogger(PayoutAdministrationService.class);

    private final PayoutPersistencePort payouts;
    private final MerchantSettlementService settlements;
    private final MerchantDirectory merchants;
    private final PayoutAccountSealer sealer;
    private final WithdrawalNotificationPort notifications;
    private final Clock clock;

    @Autowired
    PayoutAdministrationService(PayoutPersistencePort payouts, MerchantSettlementService settlements,
                                MerchantDirectory merchants, PayoutAccountSealer sealer,
                                WithdrawalNotificationPort notifications) {
        this(payouts, settlements, merchants, sealer, notifications, Clock.systemUTC());
    }

    PayoutAdministrationService(PayoutPersistencePort payouts, MerchantSettlementService settlements,
                                MerchantDirectory merchants, PayoutAccountSealer sealer,
                                WithdrawalNotificationPort notifications, Clock clock) {
        this.payouts = payouts;
        this.settlements = settlements;
        this.merchants = merchants;
        this.sealer = sealer;
        this.notifications = notifications;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<WithdrawalAdminView> withdrawals(WithdrawalStatus status, PageWindow window) {
        PageResult<MerchantWithdrawal> page = payouts.findWithdrawalsByStatus(Objects.requireNonNull(status, "status"),
                window);
        Map<Long, MerchantSummary> shops = merchants.summariesOf(
                page.content().stream().map(MerchantWithdrawal::merchantId).distinct().toList());
        return page.map(withdrawal -> toView(withdrawal, shops.get(withdrawal.merchantId())));
    }

    @Override
    @Transactional(readOnly = true)
    public long countWithdrawals(WithdrawalStatus status) {
        return payouts.countWithdrawalsByStatus(Objects.requireNonNull(status, "status"));
    }

    @Override
    @Transactional
    public WithdrawalPayout startPayout(long withdrawalId, long adminUserId) {
        MerchantWithdrawal withdrawal = lockWithdrawal(withdrawalId);
        withdrawal.startPayout(adminUserId, clock.instant());
        MerchantWithdrawal claimed = payouts.save(withdrawal);
        PayoutAccount account = sealer.open(claimed.merchantId(), claimed.payout());
        // 收款账户明文每取一次都留下记录：谁、为哪一笔（时间在日志行上）
        log.info("payout account revealed withdrawalNo={} merchantId={} adminUserId={}", claimed.withdrawalNo(),
                claimed.merchantId(), adminUserId);
        return new WithdrawalPayout(view(claimed), account.holderName(), account.accountNo());
    }

    @Override
    @Transactional
    public WithdrawalAdminView markPaid(long withdrawalId, long adminUserId, String paymentReference) {
        MerchantWithdrawal withdrawal = lockWithdrawal(withdrawalId);
        withdrawal.markPaid(adminUserId, paymentReference, clock.instant());
        log.info("withdrawal paid withdrawalNo={} amount={} adminUserId={}", withdrawal.withdrawalNo(),
                withdrawal.amount(), adminUserId);
        MerchantWithdrawal paid = payouts.save(withdrawal);
        notify(paid, Event.MERCHANT_WITHDRAWAL_PAID, paid.paymentReference());
        return view(paid);
    }

    @Override
    @Transactional
    public WithdrawalAdminView reject(long withdrawalId, long adminUserId, String reason) {
        MerchantWithdrawal withdrawal = lockWithdrawal(withdrawalId);
        withdrawal.reject(adminUserId, reason, clock.instant());
        MerchantWithdrawal rejected = payouts.save(withdrawal);
        notify(rejected, Event.MERCHANT_WITHDRAWAL_REJECTED, rejected.rejectReason());
        return view(rejected);
    }

    @Override
    @Transactional(readOnly = true)
    public MerchantFundsView fundsOf(long merchantId) {
        SettlementSummary summary = settlements.summaryOfShop(merchantId);
        return new MerchantFundsView(summary.settledNetAmount(), summary.settledCommissionAmount(),
                summary.settledPoints(), summary.settledOrders(), summary.pendingAmount(), summary.pendingPoints(),
                summary.withdrawingAmount(), summary.withdrawnAmount(), summary.availableAmount());
    }

    /** 通知申请提现的人：一家店只有店主一个账号，申请人就是店主。 */
    private void notify(MerchantWithdrawal withdrawal, Event event, String detail) {
        notifications.publish(new WithdrawalNotice(withdrawal.requestedBy(), withdrawal.id(),
                withdrawal.withdrawalNo(), event, withdrawal.amount(), detail));
    }

    private MerchantWithdrawal lockWithdrawal(long withdrawalId) {
        return payouts.findWithdrawalForUpdate(withdrawalId).orElseThrow(() ->
                new BusinessException(404, "commerce.withdrawal.not_found", "提现记录不存在"));
    }

    private WithdrawalAdminView view(MerchantWithdrawal withdrawal) {
        return toView(withdrawal, merchants.summaryOf(withdrawal.merchantId()).orElse(null));
    }

    private static WithdrawalAdminView toView(MerchantWithdrawal withdrawal, MerchantSummary shop) {
        SealedPayoutAccount payout = withdrawal.payout();
        return new WithdrawalAdminView(withdrawal.id(), withdrawal.withdrawalNo(), withdrawal.merchantId(),
                shop == null ? null : shop.displayName(), withdrawal.amount(), withdrawal.status(), payout.method(),
                payout.accountMask(), payout.bankName(), withdrawal.requestedAt(), withdrawal.handledBy(),
                withdrawal.processingAt(), withdrawal.closedAt(), withdrawal.paymentReference(),
                withdrawal.rejectReason());
    }
}
