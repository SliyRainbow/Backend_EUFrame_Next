package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductDiscountTest {

    private static final Instant START = Instant.parse("2026-10-20T08:00:00Z");
    private static final Instant END = START.plus(Duration.ofDays(3));

    private static ProductDiscount sale(String rate) {
        return new ProductDiscount(1L, null, new BigDecimal(rate), START, END);
    }

    private static SkuPricing pricing(String amount, Long points, String original) {
        return new SkuPricing(amount == null ? null : new BigDecimal(amount), points,
                original == null ? null : new BigDecimal(original));
    }

    @Test
    void theRateIsBetweenOneAndNinePointNineTenthsWithTwoDecimalsAtMost() {
        assertThat(sale("0.1").rate()).isEqualByComparingTo("0.10");
        assertThat(sale("0.99").rate()).isEqualByComparingTo("0.99");
        for (String rate : new String[]{"0.09", "1.00", "0.855", "0"}) {
            assertThatThrownBy(() -> sale(rate)).isInstanceOfSatisfying(BusinessException.class,
                    e -> assertThat(e.getMessageKey()).isEqualTo("commerce.product_discount.invalid_rate"));
        }
    }

    @Test
    void theWindowEndsAfterItStartsAndLastsAMonthAtMost() {
        assertThatThrownBy(() -> new ProductDiscount(1L, null, new BigDecimal("0.8"), START, START))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getMessageKey()).isEqualTo("commerce.product_discount.invalid_window"));
        assertThat(new ProductDiscount(1L, null, new BigDecimal("0.8"), START, START.plus(ProductDiscount.MAX_DURATION)).endsAt())
                .isEqualTo(START.plus(ProductDiscount.MAX_DURATION));
        // 有结束时间的活动仍遵循限时时长上限。
        assertThatThrownBy(() -> new ProductDiscount(1L, null, new BigDecimal("0.8"), START,
                START.plus(ProductDiscount.MAX_DURATION).plusSeconds(1)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getMessageKey()).isEqualTo("commerce.product_discount.too_long"));
    }

    @Test
    void anOngoingDiscountHasNoEndButStillRespectsItsStartAndNameLimit() {
        var discount = new ProductDiscount(1L, " 消费立减 ", new BigDecimal("0.50"), START, null);
        assertThat(discount.name()).isEqualTo("消费立减");
        assertThat(discount.activeAt(START.minusSeconds(1))).isFalse();
        assertThat(discount.activeAt(START)).isTrue();
        assertThat(discount.activeAt(START.plus(Duration.ofDays(3650)))).isTrue();
        assertThat(discount.endsAt()).isNull();
        assertThatThrownBy(() -> new ProductDiscount(1L, "名".repeat(61), new BigDecimal("0.50"), START, null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getMessageKey()).isEqualTo("commerce.product_discount.name_too_long"));
    }

    @Test
    void itRunsFromTheStartUntilJustBeforeTheEnd() {
        ProductDiscount sale = sale("0.8");

        assertThat(sale.activeAt(START.minusSeconds(1))).isFalse();
        assertThat(sale.activeAt(START)).isTrue();
        assertThat(sale.activeAt(END.minusSeconds(1))).isTrue();
        assertThat(sale.activeAt(END)).isFalse();
    }

    @Test
    void bothPricesAreDiscountedAndTheRegularPriceBecomesTheStruckPrice() {
        SkuPricing discounted = sale("0.85").applyTo(pricing("39.90", 399L, null));

        // 33.915 → 33.92、339.15 → 339：四舍五入
        assertThat(discounted.amount()).isEqualByComparingTo("33.92");
        assertThat(discounted.points()).isEqualTo(339L);
        assertThat(discounted.originalAmount()).isEqualByComparingTo("39.90");
    }

    @Test
    void aHigherStruckPriceSetByTheShopIsKept() {
        SkuPricing discounted = sale("0.8").applyTo(pricing("39.90", null, "59.90"));

        assertThat(discounted.amount()).isEqualByComparingTo("31.92");
        assertThat(discounted.originalAmount()).isEqualByComparingTo("59.90");
    }

    @Test
    void aDiscountNeverMakesAnythingFree() {
        SkuPricing tiny = sale("0.10").applyTo(pricing("0.01", 1L, null));

        assertThat(tiny.amount()).isEqualByComparingTo("0.01");
        assertThat(tiny.points()).isEqualTo(1L);
    }

    @Test
    void aPointsOnlySkuHasNoStruckCashPrice() {
        SkuPricing discounted = sale("0.5").applyTo(pricing(null, 500L, null));

        assertThat(discounted.amount()).isNull();
        assertThat(discounted.points()).isEqualTo(250L);
        assertThat(discounted.originalAmount()).isNull();
    }
}
