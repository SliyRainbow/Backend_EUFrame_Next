package com.eypasoft.euframe.commerce.settlement.adapter.out.persistence;

import com.eypasoft.euframe.commerce.domain.PayoutMethod;
import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.commerce.settlement.application.port.out.PayoutPersistencePort;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantWithdrawal;
import com.eypasoft.euframe.commerce.settlement.domain.SealedPayoutAccount;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

/** 店铺收款账户与提现存储端口的 JPA 实现。职责只有实体与领域互转；存的都是密文与打码。 */
@Component
class JpaPayoutStorageAdapter implements PayoutPersistencePort {

    private final MerchantPayoutAccountRepository accounts;
    private final MerchantWithdrawalRepository withdrawals;
    private final Clock clock;

    @Autowired
    JpaPayoutStorageAdapter(MerchantPayoutAccountRepository accounts, MerchantWithdrawalRepository withdrawals) {
        this(accounts, withdrawals, Clock.systemUTC());
    }

    JpaPayoutStorageAdapter(MerchantPayoutAccountRepository accounts, MerchantWithdrawalRepository withdrawals,
                            Clock clock) {
        this.accounts = accounts;
        this.withdrawals = withdrawals;
        this.clock = clock;
    }

    @Override
    public Optional<SealedPayoutAccount> findAccount(long merchantId) {
        return accounts.findById(merchantId).map(entity -> new SealedPayoutAccount(
                PayoutMethod.valueOf(entity.getMethod()), entity.getAccountCipher(), entity.getAccountMask(),
                entity.getBankName()));
    }

    @Override
    public SealedPayoutAccount saveAccount(long merchantId, SealedPayoutAccount account) {
        MerchantPayoutAccountEntity entity = accounts.findById(merchantId)
                .orElseGet(() -> new MerchantPayoutAccountEntity(merchantId));
        entity.apply(account.method().name(), account.accountCipher(), account.accountMask(), account.bankName(),
                clock.instant());
        accounts.save(entity);
        return account;
    }

    @Override
    public MerchantWithdrawal save(MerchantWithdrawal withdrawal) {
        MerchantWithdrawalEntity entity = withdrawal.id() == MerchantWithdrawal.UNSAVED_ID
                ? new MerchantWithdrawalEntity(withdrawal.withdrawalNo(), withdrawal.merchantId(), withdrawal.amount(),
                        withdrawal.payout().method().name(), withdrawal.payout().accountCipher(),
                        withdrawal.payout().accountMask(), withdrawal.payout().bankName(), withdrawal.requestedBy(),
                        withdrawal.requestedAt())
                : withdrawals.findById(withdrawal.id()).orElseThrow(() ->
                        new IllegalStateException("withdrawal disappeared before save: " + withdrawal.withdrawalNo()));
        entity.apply(withdrawal.status().name(), withdrawal.handledBy(), withdrawal.processingAt(),
                withdrawal.closedAt(), withdrawal.paymentReference(), withdrawal.rejectReason());
        return toDomain(withdrawals.saveAndFlush(entity));
    }

    @Override
    public Optional<MerchantWithdrawal> findWithdrawal(long withdrawalId) {
        return withdrawals.findById(withdrawalId).map(JpaPayoutStorageAdapter::toDomain);
    }

    @Override
    public Optional<MerchantWithdrawal> findWithdrawalForUpdate(long withdrawalId) {
        return withdrawals.findByIdForUpdate(withdrawalId).map(JpaPayoutStorageAdapter::toDomain);
    }

    @Override
    public PageResult<MerchantWithdrawal> findWithdrawalsByMerchant(long merchantId, PageWindow window) {
        return toPage(withdrawals.findByMerchantIdOrderByIdDesc(merchantId, request(window)), window);
    }

    @Override
    public PageResult<MerchantWithdrawal> findWithdrawalsByStatus(WithdrawalStatus status, PageWindow window) {
        // 排队与打款中按先来后到办；办结的看最近的
        boolean pending = status == WithdrawalStatus.REQUESTED || status == WithdrawalStatus.PROCESSING;
        return toPage(pending ? withdrawals.findByStatusOrderByIdAsc(status.name(), request(window))
                : withdrawals.findByStatusOrderByIdDesc(status.name(), request(window)), window);
    }

    @Override
    public long countWithdrawalsByStatus(WithdrawalStatus status) {
        return withdrawals.countByStatus(Objects.requireNonNull(status, "status").name());
    }

    @Override
    public WithdrawalTotals withdrawalTotalsOf(long merchantId) {
        MerchantWithdrawalRepository.TotalsRow row = withdrawals.totals(merchantId);
        return new WithdrawalTotals(row.getWithdrawing(), row.getPaid());
    }

    private static PageRequest request(PageWindow window) {
        return PageRequest.of(window.number(), window.size());
    }

    private static PageResult<MerchantWithdrawal> toPage(Page<MerchantWithdrawalEntity> page, PageWindow window) {
        return PageResult.of(page.getContent().stream().map(JpaPayoutStorageAdapter::toDomain).toList(), window,
                page.getTotalElements());
    }

    private static MerchantWithdrawal toDomain(MerchantWithdrawalEntity entity) {
        return MerchantWithdrawal.rehydrate(entity.getId(), entity.getWithdrawalNo(), entity.getMerchantId(),
                entity.getAmount(), WithdrawalStatus.valueOf(entity.getStatus()),
                new SealedPayoutAccount(PayoutMethod.valueOf(entity.getPayoutMethod()), entity.getPayoutAccountCipher(),
                        entity.getPayoutAccountMask(), entity.getPayoutBankName()),
                entity.getRequestedBy(), entity.getRequestedAt(), entity.getHandledBy(), entity.getProcessingAt(),
                entity.getClosedAt(), entity.getPaymentReference(), entity.getRejectReason());
    }
}
