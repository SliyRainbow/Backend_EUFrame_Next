package com.eypasoft.euframe.user.accesspass.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 买下一档套餐会怎样：没有或已到期就新开，同级续期，低一档不卖，高一档升级；
 * 永久的不再续、永久的低分级只能用永久套餐升级，续期攒不过十年，升级后反而更早到期的要买家同意。
 */
class PassPlanTest {

    private static final Instant NOW = Instant.parse("2026-10-05T08:00:00Z");

    @Test
    void withoutAnActivePassThePlanStartsNow() {
        PassPlan month = plan(PassRating.ADULT, 30);

        assertThat(month.outcomeFor(null, NOW)).isEqualTo(available(PassChange.GRANT, NOW.plus(days(30)), false));
        AccessPass lapsed = pass(PassRating.ADULT, NOW.minus(days(1)));
        assertThat(month.outcomeFor(lapsed, NOW)).isEqualTo(available(PassChange.GRANT, NOW.plus(days(30)), false));
        // 过期的哪怕更高分级也一样新开：没有可以“降级”的东西
        assertThat(plan(PassRating.TEEN, 30).outcomeFor(lapsed, NOW))
                .isEqualTo(available(PassChange.GRANT, NOW.plus(days(30)), false));
        assertThat(plan(PassRating.ADULT, null).outcomeFor(null, NOW)).isEqualTo(available(PassChange.GRANT, null, false));
    }

    @Test
    void theSameRatingExtendsFromTheCurrentExpiry() {
        AccessPass running = pass(PassRating.MATURE, NOW.plus(days(20)));

        assertThat(plan(PassRating.MATURE, 30).outcomeFor(running, NOW))
                .isEqualTo(available(PassChange.EXTEND, NOW.plus(days(50)), false));
        assertThat(plan(PassRating.MATURE, null).outcomeFor(running, NOW))
                .isEqualTo(available(PassChange.EXTEND, null, false));
        assertThat(plan(PassRating.MATURE, 30).outcomeFor(pass(PassRating.MATURE, null), NOW))
                .isEqualTo(new PlanOutcome.Unavailable(UnavailableReason.ALREADY_PERMANENT));
    }

    @Test
    void anExtensionCannotPileUpBeyondTenYears() {
        AccessPass nearlyFull = pass(PassRating.ADULT, NOW.plus(days(3600)));

        assertThat(plan(PassRating.ADULT, 50).outcomeFor(nearlyFull, NOW))
                .isEqualTo(available(PassChange.EXTEND, NOW.plus(PassPlan.MAX_REMAINING), false));
        assertThat(plan(PassRating.ADULT, 51).outcomeFor(nearlyFull, NOW))
                .isEqualTo(new PlanOutcome.Unavailable(UnavailableReason.RENEWAL_LIMIT));
    }

    @Test
    void aLowerRatingIsNotSoldToSomeoneHoldingAHigherOne() {
        assertThat(plan(PassRating.TEEN, 365).outcomeFor(pass(PassRating.ADULT, NOW.plus(days(1))), NOW))
                .isEqualTo(new PlanOutcome.Unavailable(UnavailableReason.HIGHER_RATING_HELD));
    }

    @Test
    void anUpgradeStartsNowAndSaysWhenItEndsSoonerThanTheCurrentPass() {
        AccessPass teenForAYear = pass(PassRating.TEEN, NOW.plus(days(365)));

        assertThat(plan(PassRating.ADULT, 30).outcomeFor(teenForAYear, NOW))
                .isEqualTo(available(PassChange.UPGRADE, NOW.plus(days(30)), true));
        assertThat(plan(PassRating.ADULT, 400).outcomeFor(teenForAYear, NOW))
                .isEqualTo(available(PassChange.UPGRADE, NOW.plus(days(400)), false));
        assertThat(plan(PassRating.ADULT, null).outcomeFor(teenForAYear, NOW))
                .isEqualTo(available(PassChange.UPGRADE, null, false));
    }

    @Test
    void aPermanentLowerPassOnlyUpgradesToAnotherPermanentOne() {
        AccessPass teenForever = pass(PassRating.TEEN, null);

        assertThat(plan(PassRating.ADULT, 30).outcomeFor(teenForever, NOW))
                .isEqualTo(new PlanOutcome.Unavailable(UnavailableReason.PERMANENT_LOWER_HELD));
        assertThat(plan(PassRating.ADULT, null).outcomeFor(teenForever, NOW))
                .isEqualTo(available(PassChange.UPGRADE, null, false));
    }

    @Test
    void aPlanIsNamedRatedPricedAndBounded() {
        assertRejected(() -> new PassPlan(0, " ", null, PassRating.TEEN, 30, price(), true, 0), "content_pass.plan_name_required");
        assertRejected(() -> new PassPlan(0, "名".repeat(41), null, PassRating.TEEN, 30, price(), true, 0),
                "content_pass.plan_name_too_long");
        assertRejected(() -> new PassPlan(0, "月卡", null, null, 30, price(), true, 0), "content_pass.plan_rating_required");
        assertRejected(() -> new PassPlan(0, "月卡", null, PassRating.TEEN, 0, price(), true, 0), "content_pass.plan_duration_invalid");
        assertRejected(() -> new PassPlan(0, "月卡", null, PassRating.TEEN, 3651, price(), true, 0),
                "content_pass.plan_duration_invalid");
        assertRejected(() -> new PassPlan(0, "月卡", null, PassRating.TEEN, 30, price(), true, -1),
                "content_pass.plan_sort_order_invalid");
        PassPlan trimmed = new PassPlan(0, " 月卡 ", "  ", PassRating.TEEN, 30, price(), true, 0);
        assertThat(trimmed.name()).isEqualTo("月卡");
        assertThat(trimmed.description()).isNull();
    }

    @Test
    void ratingsAreOrderedAndOnlyTeenIsSoldWithoutAnAgeAttestation() {
        assertThat(PassRating.ADULT.outranks(PassRating.MATURE)).isTrue();
        assertThat(PassRating.TEEN.outranks(PassRating.TEEN)).isFalse();
        assertThat(PassRating.TEEN.adultsOnly()).isFalse();
        assertThat(PassRating.MATURE.adultsOnly()).isTrue();
        assertThat(PassRating.parse(" adult ")).contains(PassRating.ADULT);
        assertThat(PassRating.parse("GENERAL")).isEmpty();
    }

    @Test
    void aPassMustExpireAfterItIsGrantedAndKeepsItsRowOnRegrant() {
        assertThatThrownBy(() -> new AccessPass(1, 7, PassRating.TEEN, PassMethod.ADMIN_GRANT, 1L, NOW, NOW, null))
                .isInstanceOf(IllegalArgumentException.class);
        AccessPass current = new AccessPass(12, 7, PassRating.TEEN, PassMethod.LEGACY_VIP, null, NOW.minus(days(9)), null, "老站");

        AccessPass bought = AccessPass.purchased(current, 7, PassRating.ADULT, null, "  购买  ", NOW);

        assertThat(bought.id()).isEqualTo(12);
        assertThat(bought.method()).isEqualTo(PassMethod.PURCHASE);
        assertThat(bought.grantedBy()).isNull();
        assertThat(bought.note()).isEqualTo("购买");
        assertThat(AccessPass.grantedByAdmin(null, 7, PassRating.TEEN, null, 1L, "x".repeat(600), NOW).note())
                .hasSize(AccessPass.NOTE_MAX_LENGTH);
    }

    private static PassPlan plan(PassRating rating, Integer days) {
        return new PassPlan(1, "套餐", null, rating, days, price(), true, 0);
    }

    private static AccessPass pass(PassRating rating, Instant expiresAt) {
        return new AccessPass(3, 7, rating, PassMethod.PURCHASE, null, NOW.minus(days(400)), expiresAt, null);
    }

    private static WalletPrice price() {
        return new WalletPrice(500L, null);
    }

    private static PlanOutcome.Available available(PassChange change, Instant expiresAt, boolean shortens) {
        return new PlanOutcome.Available(change, expiresAt, shortens);
    }

    private static Duration days(long days) {
        return Duration.ofDays(days);
    }

    private static void assertRejected(Runnable action, String messageKey) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getCode()).isEqualTo(400);
            assertThat(e.getMessageKey()).isEqualTo(messageKey);
        });
    }
}
