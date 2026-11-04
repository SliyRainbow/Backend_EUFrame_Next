package com.eypasoft.euframe.commerce.settlement.domain;

import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MerchantSettlementTest {

    private static final Instant NOW = Instant.parse("2026-10-10T08:00:00Z");
    private static final BigDecimal FIVE_PERCENT = new BigDecimal("0.0500");

    @Test
    void theShopKeepsWhatIsLeftAfterTheCommission() {
        MerchantSettlement settlement = MerchantSettlement.ofMoney(9L, 11L, PaymentMethod.CASH,
                new BigDecimal("79.80"), BigDecimal.ZERO, FIVE_PERCENT, NOW);

        assertThat(settlement.grossAmount()).isEqualByComparingTo("79.80");
        assertThat(settlement.shippingAmount()).isEqualByComparingTo("0.00");
        assertThat(settlement.commissionAmount()).isEqualByComparingTo("3.99");
        assertThat(settlement.netAmount()).isEqualByComparingTo("75.81");
        assertThat(settlement.commissionRate()).isEqualByComparingTo("0.05");
        assertThat(settlement.points()).isNull();
    }

    @Test
    void shippingIsNotCommissionedAndGoesToTheShopInFull() {
        // 商品 79.80 + 运费 8.00：只抽商品的 5%（3.99），运费是店铺付给快递的成本
        MerchantSettlement settlement = MerchantSettlement.ofMoney(9L, 11L, PaymentMethod.CASH,
                new BigDecimal("87.80"), new BigDecimal("8"), FIVE_PERCENT, NOW);

        assertThat(settlement.shippingAmount()).isEqualByComparingTo("8.00");
        assertThat(settlement.commissionAmount()).isEqualByComparingTo("3.99");
        assertThat(settlement.netAmount()).isEqualByComparingTo("83.81");
    }

    @Test
    void theCommissionIsRoundedToTheCent() {
        // 10.01 × 5% = 0.5005：四舍五入到分是 0.50，成交额 = 抽成 + 所得一分不差
        MerchantSettlement settlement = MerchantSettlement.ofMoney(9L, 11L, PaymentMethod.BALANCE,
                new BigDecimal("10.01"), BigDecimal.ZERO, FIVE_PERCENT, NOW);

        assertThat(settlement.commissionAmount()).isEqualByComparingTo("0.50");
        assertThat(settlement.netAmount()).isEqualByComparingTo("9.51");
        assertThat(settlement.commissionAmount().add(settlement.netAmount())).isEqualByComparingTo("10.01");
    }

    @Test
    void aZeroRateTakesNothing() {
        MerchantSettlement settlement = MerchantSettlement.ofMoney(9L, 11L, PaymentMethod.CASH,
                new BigDecimal("0.01"), BigDecimal.ZERO, BigDecimal.ZERO, NOW);

        assertThat(settlement.commissionAmount()).isEqualByComparingTo("0.00");
        assertThat(settlement.netAmount()).isEqualByComparingTo("0.01");
    }

    @Test
    void pointsGoToTheShopkeeperInFull() {
        MerchantSettlement settlement = MerchantSettlement.ofPoints(9L, 11L, 800L, NOW);

        assertThat(settlement.points()).isEqualTo(800L);
        assertThat(settlement.grossAmount()).isNull();
        assertThat(settlement.shippingAmount()).isNull();
        assertThat(settlement.commissionAmount()).isNull();
    }

    @Test
    void nonsenseNeverGetsSettled() {
        assertThatThrownBy(() -> MerchantSettlement.ofMoney(9L, 11L, PaymentMethod.POINTS, BigDecimal.TEN,
                BigDecimal.ZERO, FIVE_PERCENT, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MerchantSettlement.ofMoney(9L, 11L, PaymentMethod.CASH, BigDecimal.TEN,
                BigDecimal.ZERO, BigDecimal.ONE, NOW)).isInstanceOf(IllegalArgumentException.class);
        // 运费不能是负数，也不能占满整笔成交额（商品总有价钱）
        assertThatThrownBy(() -> MerchantSettlement.ofMoney(9L, 11L, PaymentMethod.CASH, BigDecimal.TEN,
                new BigDecimal("-1"), FIVE_PERCENT, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MerchantSettlement.ofMoney(9L, 11L, PaymentMethod.CASH, BigDecimal.TEN,
                BigDecimal.TEN, FIVE_PERCENT, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MerchantSettlement.ofPoints(9L, 11L, 0L, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
