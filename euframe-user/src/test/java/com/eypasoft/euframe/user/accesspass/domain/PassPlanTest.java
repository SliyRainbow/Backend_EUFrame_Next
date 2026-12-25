package com.eypasoft.euframe.user.accesspass.domain;

import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;

class PassPlanTest {
    private static final Instant NOW = Instant.parse("2026-11-09T00:00:00Z");

    @Test
    void bothRatingsAndFlexibleDurationsGrantExpectedAccess() {
        for (int duration : new int[]{7, 15, 30, 365}) {
            assertThat(plan(PassRating.TEEN, duration).outcomeFor(null, NOW))
                    .isEqualTo(new PlanOutcome.Available(PassChange.GRANT, NOW.plus(Duration.ofDays(duration)), false));
            assertThat(plan(PassRating.ADULT, duration).outcomeFor(null, NOW))
                    .isEqualTo(new PlanOutcome.Available(PassChange.GRANT, NOW.plus(Duration.ofDays(duration)), false));
        }
        assertThat(plan(PassRating.TEEN, null).outcomeFor(null, NOW))
                .isEqualTo(new PlanOutcome.Available(PassChange.GRANT, null, false));
    }

    @Test
    void renewalsAddToRemainingTimeWithoutReplacingIt() {
        AccessPass current = pass(PassRating.ADULT, NOW.plus(Duration.ofDays(50)));
        assertThat(plan(PassRating.ADULT, 15).outcomeFor(current, NOW))
                .isEqualTo(new PlanOutcome.Available(PassChange.EXTEND, NOW.plus(Duration.ofDays(65)), false));
        assertThat(plan(PassRating.ADULT, 30).outcomeFor(current, NOW))
                .isEqualTo(new PlanOutcome.Available(PassChange.EXTEND, NOW.plus(Duration.ofDays(80)), false));
    }

    @Test
    void expiredPassesStartNowAndPermanentGrantsCannotBeChargedAgainForSameTier() {
        assertThat(plan(PassRating.ADULT, 15).outcomeFor(pass(PassRating.ADULT, NOW), NOW))
                .isEqualTo(new PlanOutcome.Available(PassChange.GRANT, NOW.plus(Duration.ofDays(15)), false));
        assertThat(plan(PassRating.ADULT, 30).outcomeFor(pass(PassRating.ADULT, null), NOW))
                .isEqualTo(new PlanOutcome.Unavailable(UnavailableReason.ALREADY_PERMANENT));
    }

    @Test
    void tierUpgradesAndDowngradesFollowRatingHierarchy() {
        AccessPass activeTeenLong = pass(PassRating.TEEN, NOW.plus(Duration.ofDays(90)));
        assertThat(plan(PassRating.ADULT, 30).outcomeFor(activeTeenLong, NOW))
                .isEqualTo(new PlanOutcome.Available(PassChange.UPGRADE, NOW.plus(Duration.ofDays(30)), true));
        assertThat(plan(PassRating.ADULT, 180).outcomeFor(activeTeenLong, NOW))
                .isEqualTo(new PlanOutcome.Available(PassChange.UPGRADE, NOW.plus(Duration.ofDays(180)), false));
        assertThat(plan(PassRating.TEEN, 30).outcomeFor(pass(PassRating.ADULT, NOW.plus(Duration.ofDays(10))), NOW))
                .isEqualTo(new PlanOutcome.Unavailable(UnavailableReason.HIGHER_RATING_HELD));
        assertThat(plan(PassRating.ADULT, 30).outcomeFor(pass(PassRating.TEEN, null), NOW))
                .isEqualTo(new PlanOutcome.Unavailable(UnavailableReason.PERMANENT_LOWER_HELD));
        assertThat(plan(PassRating.ADULT, null).outcomeFor(pass(PassRating.TEEN, null), NOW))
                .isEqualTo(new PlanOutcome.Available(PassChange.UPGRADE, null, false));
    }

    @Test
    void renewalsAreBoundedAndTheExactExpiryIsExcluded() {
        assertThat(plan(PassRating.ADULT, 30).outcomeFor(pass(PassRating.ADULT, NOW.plus(Duration.ofDays(3620))), NOW))
                .isEqualTo(new PlanOutcome.Available(PassChange.EXTEND, NOW.plus(PassPlan.MAX_REMAINING), false));
        assertThat(plan(PassRating.ADULT, 30).outcomeFor(pass(PassRating.ADULT, NOW.plus(Duration.ofDays(3621))), NOW))
                .isEqualTo(new PlanOutcome.Unavailable(UnavailableReason.RENEWAL_LIMIT));
        assertThat(pass(PassRating.ADULT, NOW).activeAt(NOW)).isFalse();
    }

    private static PassPlan plan(PassRating rating, Integer days) {
        return new PassPlan(1, "Premium", null, rating, days, new WalletPrice(620L, null), true, 0);
    }

    private static AccessPass pass(PassRating rating, Instant expires) {
        return new AccessPass(1, 7, rating, PassMethod.ADMIN_GRANT, 1L, NOW.minus(Duration.ofDays(1)), expires, null);
    }
}
