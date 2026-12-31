package com.eypasoft.euframe.commerce.settlement.application;

import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.commerce.settlement.application.port.out.PayoutPersistencePort;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantWithdrawal;
import com.eypasoft.euframe.commerce.settlement.domain.SealedPayoutAccount;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * 收款账户与提现存储端口的内存替身。复刻 {@code uk_merchant_withdrawal_pending}（一家店同时至多一笔排队或打款中），
 * 存取都是副本：领域对象改了不 save 就不算数，与真库一致。也记下哪些提现被锁着读过。
 */
public final class InMemoryPayouts implements PayoutPersistencePort {

    private static final Set<WithdrawalStatus> PENDING = Set.of(WithdrawalStatus.REQUESTED, WithdrawalStatus.PROCESSING);

    private final Map<Long, SealedPayoutAccount> accounts = new HashMap<>();
    private final Map<Long, MerchantWithdrawal> withdrawals = new LinkedHashMap<>();
    private final List<Long> lockedWithdrawals = new ArrayList<>();
    private final AtomicLong sequence = new AtomicLong();

    @Override
    public Optional<SealedPayoutAccount> findAccount(long merchantId) {
        return Optional.ofNullable(accounts.get(merchantId));
    }

    @Override
    public SealedPayoutAccount saveAccount(long merchantId, SealedPayoutAccount account) {
        accounts.put(merchantId, account);
        return account;
    }

    @Override
    public MerchantWithdrawal save(MerchantWithdrawal withdrawal) {
        long id = withdrawal.id() == MerchantWithdrawal.UNSAVED_ID ? sequence.incrementAndGet() : withdrawal.id();
        if (PENDING.contains(withdrawal.status()) && withdrawals.values().stream()
                .anyMatch(other -> other.id() != id && other.merchantId() == withdrawal.merchantId()
                        && PENDING.contains(other.status()))) {
            throw new DataIntegrityViolationException("uk_merchant_withdrawal_pending");
        }
        MerchantWithdrawal stored = copy(withdrawal, id);
        withdrawals.put(id, stored);
        return copy(stored, id);
    }

    @Override
    public Optional<MerchantWithdrawal> findWithdrawal(long withdrawalId) {
        return Optional.ofNullable(withdrawals.get(withdrawalId)).map(found -> copy(found, withdrawalId));
    }

    @Override
    public Optional<MerchantWithdrawal> findWithdrawalForUpdate(long withdrawalId) {
        lockedWithdrawals.add(withdrawalId);
        return findWithdrawal(withdrawalId);
    }

    @Override
    public PageResult<MerchantWithdrawal> findWithdrawalsByMerchant(long merchantId, PageWindow window) {
        return page(withdrawal -> withdrawal.merchantId() == merchantId,
                Comparator.comparingLong(MerchantWithdrawal::id).reversed(), window);
    }

    @Override
    public PageResult<MerchantWithdrawal> findWithdrawalsByStatus(WithdrawalStatus status, PageWindow window) {
        Comparator<MerchantWithdrawal> oldestFirst = Comparator.comparingLong(MerchantWithdrawal::id);
        return page(withdrawal -> withdrawal.status() == status,
                PENDING.contains(status) ? oldestFirst : oldestFirst.reversed(), window);
    }

    @Override
    public long countWithdrawalsByStatus(WithdrawalStatus status) {
        return withdrawals.values().stream()
                .filter(withdrawal -> withdrawal.status() == status)
                .count();
    }

    @Override
    public WithdrawalTotals withdrawalTotalsOf(long merchantId) {
        return new WithdrawalTotals(sum(merchantId, PENDING), sum(merchantId, Set.of(WithdrawalStatus.PAID)));
    }

    /** 被锁着读过的提现，按读的先后。 */
    public List<Long> lockedWithdrawals() {
        return List.copyOf(lockedWithdrawals);
    }

    private BigDecimal sum(long merchantId, Set<WithdrawalStatus> statuses) {
        return withdrawals.values().stream()
                .filter(withdrawal -> withdrawal.merchantId() == merchantId && statuses.contains(withdrawal.status()))
                .map(MerchantWithdrawal::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private PageResult<MerchantWithdrawal> page(Predicate<MerchantWithdrawal> filter,
                                                Comparator<MerchantWithdrawal> order, PageWindow window) {
        List<MerchantWithdrawal> matched = withdrawals.values().stream().filter(filter).sorted(order).toList();
        List<MerchantWithdrawal> content = matched.stream().skip((long) window.number() * window.size())
                .limit(window.size()).map(withdrawal -> copy(withdrawal, withdrawal.id())).toList();
        return PageResult.of(content, window, matched.size());
    }

    private static MerchantWithdrawal copy(MerchantWithdrawal source, long id) {
        return MerchantWithdrawal.rehydrate(id, source.withdrawalNo(), source.merchantId(), source.amount(),
                source.status(), source.payout(), source.requestedBy(), source.requestedAt(), source.handledBy(),
                source.processingAt(), source.closedAt(), source.paymentReference(), source.rejectReason());
    }
}
