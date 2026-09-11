package com.eypasoft.euframe.user.ledger.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.user.ledger.adapter.in.web.dto.WalletEntryDTO;
import com.eypasoft.euframe.user.ledger.adapter.out.persistence.UserWallet;
import com.eypasoft.euframe.user.ledger.adapter.out.persistence.WalletEntry;
import com.eypasoft.euframe.user.ledger.adapter.out.persistence.UserWalletRepository;
import com.eypasoft.euframe.user.ledger.adapter.out.persistence.WalletEntryRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class UserWalletService {
    public static final String BALANCE = "BALANCE";
    public static final String POINTS = "POINTS";

    private final UserWalletRepository wallets;
    private final WalletEntryRepository entries;

    public UserWalletService(UserWalletRepository wallets, WalletEntryRepository entries) {
        this.wallets = wallets;
        this.entries = entries;
    }

    @Transactional
    public void initializeAccount(Long userId) {
        if (wallets.existsById(userId)) return;
        wallets.save(UserWallet.empty(userId));
        entries.save(WalletEntry.create(userId, BALANCE, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, "ACCOUNT_OPENING", "ACCOUNT_OPENING", null, "账户开户"));
        entries.save(WalletEntry.create(userId, POINTS, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, "ACCOUNT_OPENING", "ACCOUNT_OPENING", null, "账户开户"));
    }

    @Transactional(readOnly = true)
    public UserWallet getWallet(Long userId) {
        return wallets.findById(userId).orElseThrow(() -> new BusinessException("用户钱包不存在"));
    }

    @Transactional(readOnly = true)
    public Map<Long, WalletSnapshot> getWalletSnapshots(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) return Map.of();
        return wallets.findAllById(userIds).stream().collect(Collectors.toUnmodifiableMap(
                UserWallet::getUserId,
                wallet -> new WalletSnapshot(wallet.getBalance(), wallet.getPoints())
        ));
    }

    @Transactional(readOnly = true)
    public WalletSnapshot getWalletSnapshot(Long userId) {
        return wallets.findById(userId)
                .map(wallet -> new WalletSnapshot(wallet.getBalance(), wallet.getPoints()))
                .orElse(WalletSnapshot.empty());
    }

    @Transactional(readOnly = true)
    public PageResult<WalletEntryDTO> getHistory(Long userId, String type, int page, int size) {
        String assetType = normalizeType(type);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        Pageable pageable = PageRequest.of(safePage - 1, safeSize);
        Page<WalletEntryDTO> history = entries
                .findByUserIdAndAssetTypeOrderByCreatedAtDescIdDesc(userId, assetType, pageable)
                .map(WalletEntryDTO::from);
        return new PageResult<>(
                history.getContent(), history.getTotalElements(), history.getTotalPages(), history.getNumber(),
                history.getSize(), history.isFirst(), history.isLast(), history.isEmpty(), history.getNumberOfElements()
        );
    }

    /** Called by growth/reward transactions after the reward fact has been reserved. */
    @Transactional
    public void creditPoints(Long userId, long amount, String businessType, String businessKey,
                             Long operatorUserId, String description) {
        if (amount == 0) return;
        UserWallet wallet = requireForUpdate(userId);
        if (entries.existsByUserIdAndAssetTypeAndBusinessKey(userId, POINTS, businessKey)) return;

        BigDecimal before = BigDecimal.valueOf(wallet.getPoints());
        long afterValue = Math.addExact(wallet.getPoints(), amount);
        if (afterValue < 0) throw new BusinessException("积分余额不足");
        BigDecimal after = BigDecimal.valueOf(afterValue);

        wallet.setPoints(afterValue);
        entries.save(WalletEntry.create(userId, POINTS, BigDecimal.valueOf(amount), before, after,
                businessType, businessKey, operatorUserId, description));
        wallets.save(wallet);
    }

    @Transactional
    public UserWallet adjustTo(Long userId, BigDecimal targetBalance, Long targetPoints,
                               String businessKey, Long operatorUserId, String description) {
        UserWallet wallet = requireForUpdate(userId);
        boolean balanceRequested = targetBalance != null;
        boolean pointsRequested = targetPoints != null;
        boolean balanceDone = !balanceRequested
                || entries.existsByUserIdAndAssetTypeAndBusinessKey(userId, BALANCE, businessKey);
        boolean pointsDone = !pointsRequested
                || entries.existsByUserIdAndAssetTypeAndBusinessKey(userId, POINTS, businessKey);

        if (balanceDone && pointsDone) return wallet;
        if (balanceDone || pointsDone) {
            throw new BusinessException(409, "幂等键已被不同的钱包调整请求使用");
        }

        if (balanceRequested) {
            BigDecimal before = wallet.getBalance();
            BigDecimal normalizedTarget = targetBalance.setScale(2, java.math.RoundingMode.UNNECESSARY);
            BigDecimal delta = normalizedTarget.subtract(before);
            wallet.setBalance(normalizedTarget);
            entries.save(WalletEntry.create(userId, BALANCE, delta, before, normalizedTarget,
                    "ADMIN_ADJUST", businessKey, operatorUserId, description));
        }

        if (pointsRequested) {
            long beforeValue = wallet.getPoints();
            long delta = Math.subtractExact(targetPoints, beforeValue);
            wallet.setPoints(targetPoints);
            entries.save(WalletEntry.create(userId, POINTS, BigDecimal.valueOf(delta),
                    BigDecimal.valueOf(beforeValue), BigDecimal.valueOf(targetPoints),
                    "ADMIN_ADJUST", businessKey, operatorUserId, description));
        }

        return wallets.save(wallet);
    }

    private UserWallet requireForUpdate(Long userId) {
        return wallets.findByUserIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException("用户钱包不存在"));
    }

    public record WalletSnapshot(BigDecimal balance, long points) {
        public static WalletSnapshot empty() {
            return new WalletSnapshot(BigDecimal.ZERO, 0L);
        }
    }

    private static String normalizeType(String type) {
        String value = type == null ? BALANCE : type.trim().toUpperCase(Locale.ROOT);
        if (!BALANCE.equals(value) && !POINTS.equals(value)) {
            throw new BusinessException("钱包流水类型不支持");
        }
        return value;
    }
}
