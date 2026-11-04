package com.eypasoft.euframe.commerce.merchant.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpendDiscountTest {

    private static final Instant NOW = Instant.parse("2026-10-20T08:00:00Z");

    private static SpendDiscount.Tier tier(String threshold, String discount) {
        return new SpendDiscount.Tier(new BigDecimal(threshold), new BigDecimal(discount));
    }

    private static void assertRejected(Runnable creation, String key) {
        assertThatThrownBy(creation::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getMessageKey()).isEqualTo(key));
    }

    @Test
    void theHighestTierReachedIsTaken() {
        SpendDiscount discount = new SpendDiscount(List.of(tier("200", "40"), tier("100", "15"), tier("50", "5")),
                null, null);

        assertThat(discount.tiers()).extracting(SpendDiscount.Tier::threshold)
                .containsExactly(new BigDecimal("50.00"), new BigDecimal("100.00"), new BigDecimal("200.00"));
        assertThat(discount.discountFor(new BigDecimal("49.99"), NOW)).isEqualByComparingTo("0");
        assertThat(discount.discountFor(new BigDecimal("50.00"), NOW)).isEqualByComparingTo("5");
        assertThat(discount.discountFor(new BigDecimal("199.99"), NOW)).isEqualByComparingTo("15");
        assertThat(discount.discountFor(new BigDecimal("1000"), NOW)).isEqualByComparingTo("40");
    }

    @Test
    void nothingIsTakenOffOutsideTheCampaign() {
        SpendDiscount discount = new SpendDiscount(List.of(tier("50", "5")), NOW, NOW.plusSeconds(3600));

        assertThat(discount.discountFor(new BigDecimal("80"), NOW.minusSeconds(1))).isEqualByComparingTo("0");
        assertThat(discount.discountFor(new BigDecimal("80"), NOW)).isEqualByComparingTo("5");
        assertThat(discount.discountFor(new BigDecimal("80"), NOW.plusSeconds(3600))).isEqualByComparingTo("0");
        // 都不设是长期有效
        assertThat(new SpendDiscount(List.of(tier("50", "5")), null, null).activeAt(NOW)).isTrue();
    }

    @Test
    void aHigherTierMustTakeMoreOff() {
        // 买得多反而减得少，买家会以为算错了
        assertRejected(() -> new SpendDiscount(List.of(tier("50", "10"), tier("100", "10")), null, null),
                "commerce.spend_discount.not_increasing");
        assertRejected(() -> new SpendDiscount(List.of(tier("50", "5"), tier("50.00", "8")), null, null),
                "commerce.spend_discount.duplicate_threshold");
    }

    @Test
    void eachTierTakesOffLessThanItsThresholdInWholeCents() {
        assertRejected(() -> tier("50", "50"), "commerce.spend_discount.discount_too_large");
        assertRejected(() -> tier("50", "0"), "commerce.spend_discount.invalid_discount");
        assertRejected(() -> tier("50", "4.999"), "commerce.spend_discount.invalid_discount");
        assertRejected(() -> tier("0", "0"), "commerce.spend_discount.invalid_threshold");
        assertRejected(() -> tier("1000000.01", "5"), "commerce.spend_discount.invalid_threshold");
    }

    @Test
    void aCampaignHasOneToFiveTiersAndEndsAfterItStarts() {
        assertRejected(() -> new SpendDiscount(List.of(), null, null), "commerce.spend_discount.invalid_tiers");
        List<SpendDiscount.Tier> six = IntStream.rangeClosed(1, 6)
                .mapToObj(i -> tier(String.valueOf(i * 100), String.valueOf(i * 10))).toList();
        assertRejected(() -> new SpendDiscount(six, null, null), "commerce.spend_discount.invalid_tiers");
        assertRejected(() -> new SpendDiscount(List.of(tier("50", "5")), NOW, NOW),
                "commerce.spend_discount.invalid_window");
    }
}
