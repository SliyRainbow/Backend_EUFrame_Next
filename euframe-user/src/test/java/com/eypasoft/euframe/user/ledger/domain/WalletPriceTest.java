package com.eypasoft.euframe.user.ledger.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 系统商城的标价与扣款：至少一种价、各自为正且有上限、余额按分计；按付款方式取应付；
 * 扣款按资产精度存、只扣一种资产，买家确认过的价按数值比对。
 */
class WalletPriceTest {

    @Test
    void atLeastOnePriceEachPositiveAndCapped() {
        assertRejected(() -> new WalletPrice(null, null), "wallet.price_required");
        assertRejected(() -> new WalletPrice(0L, null), "wallet.price_points_invalid");
        assertRejected(() -> new WalletPrice(WalletPrice.MAX_POINTS + 1, null), "wallet.price_points_invalid");
        assertRejected(() -> new WalletPrice(null, BigDecimal.ZERO), "wallet.price_amount_invalid");
        assertRejected(() -> new WalletPrice(null, new BigDecimal("100000.01")), "wallet.price_amount_invalid");
        // 不替管理员四舍五入
        assertRejected(() -> new WalletPrice(null, new BigDecimal("9.999")), "wallet.price_amount_invalid");

        assertThat(new WalletPrice(WalletPrice.MAX_POINTS, WalletPrice.MAX_AMOUNT).points()).isEqualTo(WalletPrice.MAX_POINTS);
        // 统一成两位小数存：库里 numeric(19, 2)，接口上也总是写到分
        assertThat(new WalletPrice(null, new BigDecimal("6")).amount()).isEqualTo(new BigDecimal("6.00"));
    }

    @Test
    void theChargeFollowsThePaymentMethodThePriceAccepts() {
        WalletPrice pointsOnly = new WalletPrice(500L, null);
        assertThat(pointsOnly.chargeFor(WalletAsset.POINTS)).isEqualTo(WalletCharge.ofPoints(500));
        assertRejected(() -> pointsOnly.chargeFor(WalletAsset.BALANCE), "wallet.payment_method_unavailable");
        assertRejected(() -> pointsOnly.chargeFor(null), "wallet.payment_method_unavailable");

        WalletPrice both = new WalletPrice(500L, new BigDecimal("6.00"));
        assertThat(both.chargeFor(WalletAsset.BALANCE)).isEqualTo(WalletCharge.ofBalance(new BigDecimal("6.00")));
    }

    @Test
    void aChargeKeepsTheAssetPrecisionAndSplitsIntoTheRecordedColumns() {
        WalletCharge points = WalletCharge.ofPoints(500);
        assertThat(points.points()).isEqualTo(500L);
        assertThat(points.amount()).isNull();
        WalletCharge balance = WalletCharge.ofBalance(new BigDecimal("6"));
        assertThat(balance.amount()).isEqualTo(new BigDecimal("6.00"));
        assertThat(balance.points()).isNull();

        assertThat(WalletCharge.of(WalletAsset.POINTS, 500L, null)).isEqualTo(points);
        assertThat(WalletCharge.of(WalletAsset.BALANCE, null, new BigDecimal("6.00"))).isEqualTo(balance);
        assertThatThrownBy(() -> WalletCharge.of(WalletAsset.POINTS, 5L, BigDecimal.ONE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WalletCharge.ofBalance(new BigDecimal("0.001"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WalletCharge.ofPoints(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aConfirmedPriceMatchesByValue() {
        assertThat(WalletCharge.ofPoints(500).matches(new BigDecimal("500.00"))).isTrue();
        assertThat(WalletCharge.ofBalance(new BigDecimal("6.00")).matches(new BigDecimal("6"))).isTrue();
        assertThat(WalletCharge.ofBalance(new BigDecimal("6.00")).matches(new BigDecimal("5.99"))).isFalse();
        // 没确认过的不算数
        assertThat(WalletCharge.ofPoints(500).matches(null)).isFalse();
    }

    private static void assertRejected(Runnable action, String messageKey) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(400);
            assertThat(e.getMessageKey()).isEqualTo(messageKey);
        });
    }
}
