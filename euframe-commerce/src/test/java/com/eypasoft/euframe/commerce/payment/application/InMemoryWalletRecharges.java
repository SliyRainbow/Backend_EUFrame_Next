package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.commerce.payment.application.port.out.WalletRechargePersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.WalletRecharge;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/** 余额充值单存储端口的内存替身。手写理由同 InMemoryPaymentAttempts。 */
final class InMemoryWalletRecharges implements WalletRechargePersistencePort {

    private final Map<Long, WalletRecharge> stored = new LinkedHashMap<>();
    private final Map<Long, Set<String>> additionalReceipts = new LinkedHashMap<>();

    @Override
    public boolean recordAdditionalReceipt(long rechargeId, String tradeNo) {
        return additionalReceipts.computeIfAbsent(rechargeId, ignored -> new HashSet<>()).add(tradeNo);
    }

    private final AtomicLong sequence = new AtomicLong();

    @Override
    public WalletRecharge save(WalletRecharge recharge) {
        long id = recharge.id() == WalletRecharge.UNSAVED_ID ? sequence.incrementAndGet() : recharge.id();
        WalletRecharge saved = WalletRecharge.rehydrate(id, recharge.payNo(), recharge.userId(),
                recharge.amount(), recharge.status(), recharge.channelTradeNo(), recharge.rawNotify(),
                recharge.notifyCount(), recharge.paidAt(), recharge.channel());
        stored.put(id, saved);
        return saved;
    }

    @Override
    public Optional<WalletRecharge> findByPayNo(String payNo) {
        return stored.values().stream().filter(r -> r.payNo().equals(payNo)).findFirst();
    }
    @Override
    public Optional<WalletRecharge> findByPayNoForUpdate(String payNo) {
        return findByPayNo(payNo);
    }

}
