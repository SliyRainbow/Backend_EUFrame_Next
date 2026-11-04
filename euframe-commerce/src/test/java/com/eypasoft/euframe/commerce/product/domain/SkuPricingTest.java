package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SkuPricingTest {

    @Test
    void acceptedPaymentMethodsAreExactlyTheNonNullPrices() {
        SkuPricing moneyOnly = new SkuPricing(new BigDecimal("39.90"), null, null);
        assertThat(moneyOnly.acceptsMoney()).isTrue();
        assertThat(moneyOnly.acceptsPoints()).isFalse();

        SkuPricing pointsOnly = new SkuPricing(null, 500L, null);
        assertThat(pointsOnly.acceptsMoney()).isFalse();
        assertThat(pointsOnly.acceptsPoints()).isTrue();

        SkuPricing either = new SkuPricing(new BigDecimal("39.90"), 500L, null);
        assertThat(either.acceptsMoney()).isTrue();
        assertThat(either.acceptsPoints()).isTrue();
    }

    @Test
    void atLeastOnePriceIsRequired() {
        assertThatThrownBy(() -> new SkuPricing(null, null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("至少设置");
    }

    @Test
    void pricesMustBePositive() {
        // 0 元的订单付不了款（现金通道不收 0 元单），「免费」不是一种报价
        for (BigDecimal amount : new BigDecimal[] {BigDecimal.ZERO, new BigDecimal("-1.00")}) {
            assertThatThrownBy(() -> new SkuPricing(amount, null, null))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("现金价必须大于 0");
        }
        for (long points : new long[] {0L, -1L}) {
            assertThatThrownBy(() -> new SkuPricing(null, points, null))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("积分价必须大于 0");
        }
        assertThat(new SkuPricing(new BigDecimal("0.01"), 1L, null).amount()).isEqualByComparingTo("0.01");
    }

    @Test
    void theUpperLimitsApplyOnlyWhenAsked() {
        SkuPricing atTheCap = new SkuPricing(SkuPricing.MAX_AMOUNT, SkuPricing.MAX_POINTS, SkuPricing.MAX_AMOUNT);
        atTheCap.requireWithinLimits();

        SkuPricing tooExpensive = new SkuPricing(SkuPricing.MAX_AMOUNT.add(new BigDecimal("0.01")), null, null);
        assertThatThrownBy(tooExpensive::requireWithinLimits)
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("现金价不能超过");
        SkuPricing inflatedStrikethrough = new SkuPricing(new BigDecimal("10.00"), null,
                SkuPricing.MAX_AMOUNT.add(BigDecimal.ONE));
        assertThatThrownBy(inflatedStrikethrough::requireWithinLimits)
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("划线价不能超过");
        assertThatThrownBy(new SkuPricing(null, SkuPricing.MAX_POINTS + 1, null)::requireWithinLimits)
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("积分价不能超过");
        // 构造本身不看上限：从库里读出来的报价只还原事实
        assertThat(tooExpensive.amount()).isGreaterThan(SkuPricing.MAX_AMOUNT);
    }

    @Test
    void scaleIsNormalisedUpButNeverRoundedDown() {
        // 19.9 -> 19.90 是无损归一，应当接受
        assertThat(new SkuPricing(new BigDecimal("19.9"), null, null).amount())
                .isEqualTo(new BigDecimal("19.90"));

        // 19.999 要四舍五入才能入库，那等于替商户改价，必须报错让他自己决定
        assertThatThrownBy(() -> new SkuPricing(new BigDecimal("19.999"), null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("两位小数");
    }

    @Test
    void strikethroughPriceMustNotMisleadTheBuyer() {
        assertThatThrownBy(() -> new SkuPricing(new BigDecimal("39.90"), null, new BigDecimal("19.90")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能低于");

        assertThatThrownBy(() -> new SkuPricing(null, 500L, new BigDecimal("99.00")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("先设置现金价");
    }

    @Test
    void equalStrikethroughPriceIsAllowed() {
        // 促销结束后划线价与实售价相等是正常过渡态，不该把商户卡住
        assertThat(new SkuPricing(new BigDecimal("39.90"), null, new BigDecimal("39.90")).originalAmount())
                .isEqualByComparingTo("39.90");
    }
}
