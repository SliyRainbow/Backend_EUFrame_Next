package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FlashSaleTest {

    private static final Instant START = Instant.parse("2026-10-20T08:00:00Z");
    private static final Instant END = START.plus(Duration.ofDays(3));

    private static FlashSale sale(String rate) {
        return new FlashSale(1L, new BigDecimal(rate), START, END);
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
                    e -> assertThat(e.getMessageKey()).isEqualTo("commerce.flash_sale.invalid_rate"));
        }
    }

    @Test
    void theWindowEndsAfterItStartsAndLastsAMonthAtMost() {
        assertThatThrownBy(() -> new FlashSale(1L, new BigDecimal("0.8"), START, START))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getMessageKey()).isEqualTo("commerce.flash_sale.invalid_window"));
        assertThat(new FlashSale(1L, new BigDecimal("0.8"), START, START.plus(FlashSale.MAX_DURATION)).endsAt())
                .isEqualTo(START.plus(FlashSale.MAX_DURATION));
        // 长期降价请直接改价
        assertThatThrownBy(() -> new FlashSale(1L, new BigDecimal("0.8"), START,
                START.plus(FlashSale.MAX_DURATION).plusSeconds(1)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getMessageKey()).isEqualTo("commerce.flash_sale.too_long"));
    }

    @Test
    void itRunsFromTheStartUntilJustBeforeTheEnd() {
        FlashSale sale = sale("0.8");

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
