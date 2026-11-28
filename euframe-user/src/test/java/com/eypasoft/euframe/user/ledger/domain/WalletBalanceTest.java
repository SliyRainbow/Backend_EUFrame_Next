package com.eypasoft.euframe.user.ledger.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 资金不变量的单元测试。
 *
 * <p>这些规则原本分散在服务里，只能靠真实数据库 + Spring 上下文才能触发；
 * 收进聚合之后可以直接测，也就有了覆盖「管理员调成负数」这类分支的成本基础——
 * 重构前这条路径没有任何测试，只会撞到数据库 CHECK 然后冒成 500。</p>
 */
class WalletBalanceTest {

    @Test
    void openingBalanceIsZero() {
        WalletBalance opening = WalletBalance.opening();

        assertThat(opening.balance()).isEqualByComparingTo("0.00");
        assertThat(opening.points()).isZero();
    }

    @Test
    void creditDerivesBeforeDeltaAndAfterConsistently() {
        WalletBalance wallet = new WalletBalance(new BigDecimal("10.00"), 5L);

        WalletMovement movement = wallet.credit(WalletAsset.POINTS, BigDecimal.valueOf(3));

        assertThat(movement.asset()).isEqualTo(WalletAsset.POINTS);
        assertThat(movement.before()).isEqualByComparingTo("5");
        assertThat(movement.delta()).isEqualByComparingTo("3");
        assertThat(movement.after()).isEqualByComparingTo("8");
        assertThat(movement.result().points()).isEqualTo(8L);
        // 另一种资产不受影响
        assertThat(movement.result().balance()).isEqualByComparingTo("10.00");
    }

    @Test
    void creditRejectsWhenItWouldGoNegative() {
        WalletBalance wallet = new WalletBalance(new BigDecimal("10.00"), 5L);

        assertThatThrownBy(() -> wallet.credit(WalletAsset.POINTS, BigDecimal.valueOf(-6)))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getStatus()).isEqualTo(400));
    }

    /** 重构前的缺口：adjustTo 没有非负校验，只有数据库 CHECK 兜底，返回 500 而不是 400。 */
    @Test
    void adjustingToANegativeTargetIsARejectedBusinessError() {
        WalletBalance wallet = new WalletBalance(new BigDecimal("10.00"), 5L);

        assertThatThrownBy(() -> wallet.moveTo(WalletAsset.BALANCE, new BigDecimal("-0.01")))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getMessageKey())
                        .isEqualTo("wallet.balance_insufficient"));
    }

    /** 重构前的缺口：三位小数会让 setScale(UNNECESSARY) 抛 ArithmeticException 冒成 500。 */
    @Test
    void tooManyDecimalsIsARejectedBusinessErrorNotAnArithmeticException() {
        WalletBalance wallet = WalletBalance.opening();

        assertThatThrownBy(() -> wallet.moveTo(WalletAsset.BALANCE, new BigDecimal("1.005")))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getMessageKey())
                        .isEqualTo("wallet.amount_scale_invalid"));
    }

    @Test
    void pointsDoNotAcceptFractionalAmounts() {
        WalletBalance wallet = WalletBalance.opening();

        assertThatThrownBy(() -> wallet.credit(WalletAsset.POINTS, new BigDecimal("1.5")))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void movementAlwaysBalances() {
        WalletBalance wallet = new WalletBalance(new BigDecimal("42.50"), 0L);

        WalletMovement movement = wallet.moveTo(WalletAsset.BALANCE, new BigDecimal("17.25"));

        assertThat(movement.before().add(movement.delta())).isEqualByComparingTo(movement.after());
        assertThat(movement.delta()).isEqualByComparingTo("-25.25");
        assertThat(movement.isNoop()).isFalse();
    }

    @Test
    void adjustingToTheSameValueIsANoop() {
        WalletBalance wallet = new WalletBalance(new BigDecimal("42.50"), 0L);

        assertThat(wallet.moveTo(WalletAsset.BALANCE, new BigDecimal("42.50")).isNoop()).isTrue();
    }

    @Test
    void anInvalidAssetTypeIsRejectedAtParseTime() {
        assertThatThrownBy(() -> WalletAsset.parse("GOLD"))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getMessageKey())
                        .isEqualTo("wallet.asset_unsupported"));
    }

    @Test
    void aNullAssetTypeDefaultsToBalanceForBackwardCompatibility() {
        assertThat(WalletAsset.parse(null)).isEqualTo(WalletAsset.BALANCE);
    }

    @Test void journalPrecisionBoundsAreValidatedBeforePersistence() {
        assertThatThrownBy(() -> WalletBalance.opening().moveTo(WalletAsset.BALANCE, new BigDecimal("100000000000000000")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> WalletBalance.opening().moveTo(WalletAsset.POINTS, BigDecimal.valueOf(Long.MAX_VALUE)))
                .isInstanceOf(BusinessException.class);
    }
}
