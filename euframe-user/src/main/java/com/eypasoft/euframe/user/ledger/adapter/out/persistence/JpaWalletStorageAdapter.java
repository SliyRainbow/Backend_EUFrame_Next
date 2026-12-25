package com.eypasoft.euframe.user.ledger.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.ledger.application.port.out.WalletPersistencePort;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import com.eypasoft.euframe.user.ledger.domain.WalletBalance;
import com.eypasoft.euframe.user.ledger.domain.WalletHistoryEntry;
import com.eypasoft.euframe.user.ledger.domain.WalletMovement;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 钱包出站端口的 JPA 实现。
 *
 * <p>JPA 实体与 Spring Data 的分页类型到此为止，不再向上层泄露：之前
 * {@code UserWalletService.getWallet} 直接把可变的托管实体交给调用方，任何人都能
 * {@code setBalance()} 绕过全部业务规则。</p>
 */
@Component
public class JpaWalletStorageAdapter implements WalletPersistencePort {

    private final UserWalletRepository wallets;
    private final WalletEntryRepository entries;

    public JpaWalletStorageAdapter(UserWalletRepository wallets, WalletEntryRepository entries) {
        this.wallets = wallets;
        this.entries = entries;
    }

    @Override
    public boolean exists(long userId) {
        return wallets.existsById(userId);
    }

    @Override
    public void create(long userId, WalletBalance opening) {
        UserWallet wallet = UserWallet.empty(userId);
        apply(wallet, opening);
        wallets.save(wallet);
    }

    @Override
    public Optional<WalletBalance> find(long userId) {
        return wallets.findById(userId).map(JpaWalletStorageAdapter::toBalance);
    }

    @Override
    public Map<Long, WalletBalance> findAll(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) return Map.of();
        return wallets.findAllById(userIds).stream()
                .collect(Collectors.toUnmodifiableMap(UserWallet::getUserId, JpaWalletStorageAdapter::toBalance));
    }

    @Override
    public Optional<WalletBalance> lockForUpdate(long userId) {
        return wallets.findByUserIdForUpdate(userId).map(JpaWalletStorageAdapter::toBalance);
    }

    @Override
    public void save(long userId, WalletBalance balance) {
        // 同事务内 lockForUpdate 已把实体放进持久化上下文，这里是一级缓存命中，不产生额外查询
        UserWallet wallet = wallets.findById(userId)
                .orElseThrow(() -> new BusinessException(404, "wallet.not_found", "用户钱包不存在"));
        apply(wallet, balance);
        wallets.save(wallet);
    }

    @Override
    public java.util.List<RecordedChange> findChanges(long userId, String businessKey) {
        return entries.findByUserIdAndBusinessKey(userId, businessKey).stream()
                .map(entry -> new RecordedChange(WalletAsset.parse(entry.getAssetType()), entry.getAmount(),
                        entry.getBalanceAfter(), entry.getBusinessType(), entry.getOperatorUserId(), entry.getDescription()))
                .toList();
    }

    @Override
    public void appendEntry(long userId, WalletMovement movement, String businessType, String businessKey,
                            Long operatorUserId, String description) {
        entries.save(WalletEntry.create(userId, movement.asset().name(), movement.delta(),
                movement.before(), movement.after(), businessType, businessKey, operatorUserId, description));
    }

    @Override
    public PageResult<WalletHistoryEntry> history(long userId, WalletAsset asset, PageWindow window) {
        window.offset(); // The Spring Data adapter preserves the shared pagination depth bound.
        Page<WalletEntry> page = entries.findByUserIdAndAssetTypeOrderByCreatedAtDescIdDesc(
                userId, asset.name(), PageRequest.of(window.number(), window.size()));
        return PageResult.of(page.getContent().stream().map(JpaWalletStorageAdapter::toHistoryEntry).toList(),
                window, page.getTotalElements());
    }

    private static void apply(UserWallet wallet, WalletBalance balance) {
        wallet.setBalance(balance.balance());
        wallet.setPoints(balance.points());
    }

    private static WalletBalance toBalance(UserWallet wallet) {
        BigDecimal balance = wallet.getBalance() == null ? BigDecimal.ZERO : wallet.getBalance();
        return new WalletBalance(balance, wallet.getPoints() == null ? 0L : wallet.getPoints());
    }

    private static WalletHistoryEntry toHistoryEntry(WalletEntry entry) {
        return new WalletHistoryEntry(entry.getId(), entry.getUserId(), WalletAsset.parse(entry.getAssetType()),
                entry.getAmount(), entry.getBalanceBefore(), entry.getBalanceAfter(),
                entry.getBusinessType(), entry.getBusinessKey(), entry.getDescription(), entry.getCreatedAt());
    }
}
