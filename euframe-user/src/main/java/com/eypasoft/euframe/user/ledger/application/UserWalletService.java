package com.eypasoft.euframe.user.ledger.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.WalletPayment;
import com.eypasoft.euframe.user.ledger.application.port.out.WalletPersistencePort;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import com.eypasoft.euframe.user.ledger.domain.WalletBalance;
import com.eypasoft.euframe.user.ledger.domain.WalletHistoryEntry;
import com.eypasoft.euframe.user.ledger.domain.WalletMovement;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.EnumMap;
import java.util.Objects;

/**
 * 钱包用例编排：加锁、幂等判定、调用聚合、持久化。
 *
 * <p>余额规则（非负、精度、差额推导）全部在 {@link WalletBalance} 里，这里不再重复实现；
 * 持久化细节在 {@link WalletPersistencePort} 后面，本类不认识 JPA。</p>
 */
@Service
public class UserWalletService implements WalletPayment {

    private static final String ACCOUNT_OPENING = "ACCOUNT_OPENING";
    private static final String ADMIN_ADJUST = "ADMIN_ADJUST";
    private static final int MAX_PAGE_SIZE = 100;

    private final WalletPersistencePort storage;

    public UserWalletService(WalletPersistencePort storage) {
        this.storage = storage;
    }

    /** 开户：写入零余额并为每种资产各记一条开户流水，便于日后对账从第一条开始。 */
    @Transactional
    public void initializeAccount(Long userId) {
        if (storage.exists(userId)) return;
        WalletBalance opening = WalletBalance.opening();
        storage.create(userId, opening);
        for (WalletAsset asset : WalletAsset.values()) {
            storage.appendEntry(userId, opening.moveTo(asset, opening.amountOf(asset)),
                    ACCOUNT_OPENING, ACCOUNT_OPENING, null, "账户开户");
        }
    }

    @Transactional(readOnly = true)
    public WalletBalance getWallet(Long userId) {
        return storage.find(userId)
                .orElseThrow(() -> new BusinessException(404, "wallet.not_found", "用户钱包不存在"));
    }

    @Transactional(readOnly = true)
    public Map<Long, WalletBalance> getWalletSnapshots(Collection<Long> userIds) {
        return storage.findAll(userIds);
    }

    /** 主页等展示场景：钱包尚未开户时按零余额展示，不抛异常。 */
    @Transactional(readOnly = true)
    public WalletBalance getWalletSnapshot(Long userId) {
        return storage.find(userId).orElseGet(WalletBalance::opening);
    }

    @Transactional(readOnly = true)
    public PageResult<WalletHistoryEntry> getHistory(Long userId, String type, int page, int size) {
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        return storage.history(userId, WalletAsset.parse(type),
                new PageWindow(Math.max(1, page) - 1, safeSize));
    }

    /** 成长奖励在 reward fact 落库后调用；businessKey 保证同一奖励只入账一次。 */
    @Transactional
    public void creditPoints(Long userId, long amount, String businessType, String businessKey,
                             Long operatorUserId, String description) {
        if (amount == 0) return;
        requireBusinessKey(businessKey);
        WalletBalance current = requireForUpdate(userId);
        var previous = storage.findChanges(userId, businessKey);
        if (!previous.isEmpty()) {
            var recorded = previous.getFirst();
            if (previous.size() != 1 || recorded.asset() != WalletAsset.POINTS
                    || recorded.amount().compareTo(BigDecimal.valueOf(amount)) != 0
                    || !sameOperation(recorded, businessType, operatorUserId, description)) throw keyConflict();
            return;
        }

        WalletMovement movement = current.credit(WalletAsset.POINTS, BigDecimal.valueOf(amount));
        storage.appendEntry(userId, movement, businessType, businessKey, operatorUserId, description);
        storage.save(userId, movement.result());
    }

    /**
     * 扣减积分（商城订单结算）。与 {@link #creditPoints} 是同一套协议：
     * 行锁下先查流水回放幂等，键已被不同请求占用是 409；扣减以负差额入账，
     * 余额不足由 {@link WalletBalance#credit} 拒绝（400 wallet.balance_insufficient）。
     */
    @Override
    @Transactional
    public void debitPoints(long userId, long amount, String businessType, String businessKey,
                            String description) {
        if (amount <= 0) {
            throw new BusinessException(400, "wallet.debit_amount_invalid", "扣减金额必须为正");
        }
        requireBusinessKey(businessKey);
        WalletBalance current = requireForUpdate(userId);
        var previous = storage.findChanges(userId, businessKey);
        if (!previous.isEmpty()) {
            var recorded = previous.getFirst();
            // 重放只认「同一笔扣款」：资产、金额（扣减记负数差额）、业务类型与描述都必须一致，
            // 否则是同一个幂等键被另一笔请求占用。
            if (previous.size() != 1 || recorded.asset() != WalletAsset.POINTS
                    || recorded.amount().compareTo(BigDecimal.valueOf(-amount)) != 0
                    || !sameOperation(recorded, businessType, null, description)) throw keyConflict();
            return;
        }

        WalletMovement movement = current.credit(WalletAsset.POINTS, BigDecimal.valueOf(-amount));
        storage.appendEntry(userId, movement, businessType, businessKey, null, description);
        storage.save(userId, movement.result());
    }

    /** 退回买家为订单付出的积分（商城售后退款）：就是一笔以退款单号为幂等键、没有操作人的积分入账。 */
    @Override
    @Transactional
    public void refundPoints(long userId, long amount, String businessType, String businessKey,
                             String description) {
        if (amount <= 0) {
            throw new BusinessException(400, "wallet.refund_amount_invalid", "退回金额必须为正");
        }
        creditPoints(userId, amount, businessType, businessKey, null, description);
    }

    /** 商城结算：把买家为订单付出的积分记给店主。与退回积分一样，是一笔没有操作人的积分入账。 */
    @Override
    @Transactional
    public void settlePoints(long userId, long amount, String businessType, String businessKey,
                             String description) {
        if (amount <= 0) {
            throw new BusinessException(400, "wallet.settle_amount_invalid", "结算积分必须为正");
        }
        creditPoints(userId, amount, businessType, businessKey, null, description);
    }

    /** 扣减现金余额（商城订单结算）。幂等协议与 {@link #debitPoints} 相同，资产是 BALANCE。 */
    @Override
    @Transactional
    public void debitBalance(long userId, BigDecimal amount, String businessType, String businessKey,
                             String description) {
        moveBalance(userId, amount, businessType, businessKey, description, false);
    }

    /** 充值入账（商城余额充值结算）。幂等键是充值单号：重复通知/补单不重复入账。 */
    @Override
    @Transactional
    public void creditBalance(long userId, BigDecimal amount, String businessType, String businessKey,
                              String description) {
        moveBalance(userId, amount, businessType, businessKey, description, true);
    }

    /**
     * 现金余额的统一增减入口。与积分同一套协议：行锁 → findChanges 幂等回放
     * （资产/金额/业务类型/描述必须一致，键冲突 409）→ 聚合算出流水三元组 → 落库。
     * 扣减以负差额入账，余额不足由聚合拒绝（400 wallet.balance_insufficient）。
     */
    private void moveBalance(long userId, BigDecimal amount, String businessType, String businessKey,
                             String description, boolean credit) {
        if (amount == null || amount.signum() <= 0) {
            throw new BusinessException(400, "wallet.debit_amount_invalid", "金额必须为正");
        }
        requireBusinessKey(businessKey);
        WalletBalance current = requireForUpdate(userId);
        var previous = storage.findChanges(userId, businessKey);
        if (!previous.isEmpty()) {
            var recorded = previous.getFirst();
            BigDecimal expectedDelta = credit ? amount : amount.negate();
            if (previous.size() != 1 || recorded.asset() != WalletAsset.BALANCE
                    || recorded.amount().compareTo(expectedDelta) != 0
                    || !sameOperation(recorded, businessType, null, description)) throw keyConflict();
            return;
        }

        WalletMovement movement = current.credit(WalletAsset.BALANCE, credit ? amount : amount.negate());
        storage.appendEntry(userId, movement, businessType, businessKey, null, description);
        storage.save(userId, movement.result());
    }

    /**
     * 管理员把余额/积分调整到目标值。
     *
     * <p>允许只调整一种资产。重放必须与原请求的资产集合、目标值、操作人和原因一致，
     * 未填写的资产不算“已执行”。校验和写入都在钱包行锁下进行。</p>
     */
    @Transactional
    public WalletBalance adjustTo(Long userId, BigDecimal targetBalance, Long targetPoints,
                                  String businessKey, Long operatorUserId, String description) {
        if (targetBalance == null && targetPoints == null) {
            throw new BusinessException(400, "wallet.adjustment_required", "余额和积分至少填写一项");
        }
        requireBusinessKey(businessKey);
        WalletBalance current = requireForUpdate(userId);
        var targets = new EnumMap<WalletAsset, BigDecimal>(WalletAsset.class);
        if (targetBalance != null) targets.put(WalletAsset.BALANCE, current.moveTo(WalletAsset.BALANCE, targetBalance).after());
        if (targetPoints != null) targets.put(WalletAsset.POINTS, current.moveTo(WalletAsset.POINTS, BigDecimal.valueOf(targetPoints)).after());
        var previous = storage.findChanges(userId, businessKey);
        if (!previous.isEmpty()) {
            if (previous.size() != targets.size() || previous.stream().anyMatch(entry ->
                    !targets.containsKey(entry.asset()) || targets.get(entry.asset()).compareTo(entry.after()) != 0
                            || !sameOperation(entry, ADMIN_ADJUST, operatorUserId, description))) throw keyConflict();
            return current;
        }

        WalletBalance next = current;
        if (targetBalance != null) {
            next = applyAdjustment(userId, next, WalletAsset.BALANCE, targetBalance, businessKey,
                    operatorUserId, description);
        }
        if (targetPoints != null) {
            next = applyAdjustment(userId, next, WalletAsset.POINTS, BigDecimal.valueOf(targetPoints),
                    businessKey, operatorUserId, description);
        }
        storage.save(userId, next);
        return next;
    }

    private WalletBalance applyAdjustment(Long userId, WalletBalance current, WalletAsset asset,
                                          BigDecimal target, String businessKey, Long operatorUserId,
                                          String description) {
        WalletMovement movement = current.moveTo(asset, target);
        storage.appendEntry(userId, movement, ADMIN_ADJUST, businessKey, operatorUserId, description);
        return movement.result();
    }

    private WalletBalance requireForUpdate(Long userId) {
        return storage.lockForUpdate(userId)
                .orElseThrow(() -> new BusinessException(404, "wallet.not_found", "用户钱包不存在"));
    }

    private static boolean sameOperation(WalletPersistencePort.RecordedChange entry, String businessType,
                                         Long operator, String description) {
        return Objects.equals(entry.businessType(), businessType) && Objects.equals(entry.operatorUserId(), operator)
                && Objects.equals(entry.description(), description);
    }

    private static void requireBusinessKey(String key) {
        if (key == null || key.isBlank() || key.length() > 160) {
            throw new BusinessException(400, "wallet.business_key_invalid", "钱包操作幂等键无效");
        }
    }

    private static BusinessException keyConflict() {
        return new BusinessException(409, "wallet.idempotency_key_conflict", "幂等键已被不同的钱包调整请求使用");
    }
}
