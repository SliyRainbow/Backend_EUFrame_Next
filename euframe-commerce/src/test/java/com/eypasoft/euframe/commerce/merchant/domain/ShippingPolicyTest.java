package com.eypasoft.euframe.commerce.merchant.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShippingPolicyTest {

    private static final ShippingPolicy EIGHT_OR_80_POINTS =
            new ShippingPolicy(new BigDecimal("8"), 80L, new BigDecimal("99"), 1000L);

    @Test
    void anOrderPaysShippingOnlyInTheCurrenciesItCanBePaidIn() {
        // 两样都收的单：现金付收 8 元、积分付收 80 积分（下单时还不知道用哪种付）
        assertThat(EIGHT_OR_80_POINTS.chargeFor(new BigDecimal("39.90"), 400L, true, true))
                .isEqualTo(new ShippingCharge(new BigDecimal("8.00"), 80L));
        // 只收现金的单不收积分运费，只收积分的单不收现金运费
        assertThat(EIGHT_OR_80_POINTS.chargeFor(new BigDecimal("39.90"), 0L, true, false))
                .isEqualTo(new ShippingCharge(new BigDecimal("8.00"), 0L));
        assertThat(EIGHT_OR_80_POINTS.chargeFor(BigDecimal.ZERO, 400L, false, true))
                .isEqualTo(new ShippingCharge(new BigDecimal("0.00"), 80L));
    }

    @Test
    void reachingTheThresholdWaivesThatCurrencysShipping() {
        assertThat(EIGHT_OR_80_POINTS.chargeFor(new BigDecimal("99.00"), 400L, true, true))
                .isEqualTo(new ShippingCharge(new BigDecimal("0.00"), 80L));
        assertThat(EIGHT_OR_80_POINTS.chargeFor(new BigDecimal("98.99"), 1000L, true, true))
                .isEqualTo(new ShippingCharge(new BigDecimal("8.00"), 0L));
        // 没设门槛就不包邮；没设过运费的店一律包邮
        assertThat(new ShippingPolicy(new BigDecimal("8"), 0L, null, null)
                .chargeFor(new BigDecimal("10000"), 0L, true, true).amount()).isEqualByComparingTo("8");
        assertThat(ShippingPolicy.FREE.chargeFor(new BigDecimal("1"), 1L, true, true)).isEqualTo(ShippingCharge.NONE);
    }

    @Test
    void feesAndThresholdsStayWithinSensibleBounds() {
        assertThat(new ShippingPolicy(new BigDecimal("8.5"), 0L, null, null).feeAmount()).isEqualTo(new BigDecimal("8.50"));
        assertThatThrownBy(() -> new ShippingPolicy(new BigDecimal("-1"), 0L, null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("现金运费");
        assertThatThrownBy(() -> new ShippingPolicy(new BigDecimal("8.001"), 0L, null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("两位小数");
        assertThatThrownBy(() -> new ShippingPolicy(new BigDecimal("1000"), 0L, null, null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new ShippingPolicy(null, 0L, null, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new ShippingPolicy(BigDecimal.ZERO, -1L, null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("积分运费");
        assertThatThrownBy(() -> new ShippingPolicy(BigDecimal.ZERO, 0L, BigDecimal.ZERO, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("包邮门槛");
        assertThatThrownBy(() -> new ShippingPolicy(BigDecimal.ZERO, 0L, null, 0L))
                .isInstanceOf(BusinessException.class).hasMessageContaining("包邮门槛");
    }
}
