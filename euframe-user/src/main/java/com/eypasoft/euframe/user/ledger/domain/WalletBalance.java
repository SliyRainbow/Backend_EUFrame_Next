package com.eypasoft.euframe.user.ledger.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 不可变的钱包余额状态值对象；账户身份、加锁、幂等和事务由用例/持久化端口管理。
 *
 * <p>资金域的不变量必须只有一个归属地。之前「非负」这条规则在 {@code creditPoints} 里有、
 * 在 {@code adjustTo} 里没有——管理员把余额调成负数只会撞到数据库 CHECK，返回 500 而不是
 * 可读的 400。现在任何路径都拿不到一个余额为负的 {@code WalletBalance}。</p>
 *
 * <p>不可变：每次变更返回新实例，配合悲观锁由应用层负责持久化。</p>
 */
public record WalletBalance(BigDecimal balance, long points) {
    private static final BigDecimal MAX_JOURNAL_AMOUNT = new BigDecimal("99999999999999999.99");

    public WalletBalance {
        balance = normalize(balance);
        requireNonNegative(WalletAsset.BALANCE, balance);
        requireNonNegative(WalletAsset.POINTS, BigDecimal.valueOf(points));
    }

    /** 开户初始状态。 */
    public static WalletBalance opening() {
        return new WalletBalance(BigDecimal.ZERO, 0L);
    }

    public BigDecimal amountOf(WalletAsset asset) {
        return asset == WalletAsset.BALANCE ? balance : BigDecimal.valueOf(points);
    }

    /** 增减指定资产。amount 可为负（扣减），结果为负时拒绝。 */
    public WalletMovement credit(WalletAsset asset, BigDecimal amount) {
        return moveTo(asset, amountOf(asset).add(requireScale(asset, amount)));
    }

    /** 把指定资产调整到目标值（管理员改值语义），并派生出应记的流水。 */
    public WalletMovement moveTo(WalletAsset asset, BigDecimal target) {
        BigDecimal before = amountOf(asset);
        BigDecimal after = requireScale(asset, target);
        requireNonNegative(asset, after);
        // Both money and integral points are recorded in numeric(19,2) journal columns.
        if (after.compareTo(MAX_JOURNAL_AMOUNT) > 0) {
            throw new BusinessException(400, "wallet.amount_out_of_range", "余额或积分超过可记账范围");
        }
        WalletBalance result = asset == WalletAsset.BALANCE
                ? new WalletBalance(after, points)
                : new WalletBalance(balance, after.longValueExact());
        return new WalletMovement(asset, before, after.subtract(before), after, result);
    }

    private static BigDecimal normalize(BigDecimal value) {
        return requireScale(WalletAsset.BALANCE, value == null ? BigDecimal.ZERO : value);
    }

    /** 精度不合法属于输入错误，必须是 400 而不是 ArithmeticException 冒成 500。 */
    private static BigDecimal requireScale(WalletAsset asset, BigDecimal value) {
        java.util.Objects.requireNonNull(asset, "asset");
        if (value == null) throw new BusinessException(400, "wallet.amount_required", "金额不能为空");
        try {
            return value.setScale(asset.scale(), RoundingMode.UNNECESSARY);
        } catch (ArithmeticException tooPrecise) {
            throw new BusinessException(400, "wallet.amount_scale_invalid",
                    "金额最多支持 %d 位小数".formatted(asset.scale()), asset.scale());
        }
    }

    private static void requireNonNegative(WalletAsset asset, BigDecimal value) {
        if (value.signum() < 0) {
            throw new BusinessException(400, "wallet.balance_insufficient",
                    asset == WalletAsset.POINTS ? "积分余额不足" : "账户余额不足");
        }
    }
}
