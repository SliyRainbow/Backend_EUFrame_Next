package com.eypasoft.euframe.user.accesspass.domain;

import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;

class PassPlanTest {
    private static final Instant NOW = Instant.parse("2026-11-09T00:00:00Z");

    @Test
    void bothPlansGrantTheSameAccessAndOnlyDifferInDuration() {
        for (int duration : new int[]{15, 30}) {
            assertThat(plan(PassRating.ADULT, duration).outcomeFor(null, NOW))
                    .isEqualTo(new PlanOutcome.Available(PassChange.GRANT, NOW.plus(Duration.ofDays(duration)), false));
        }
    }

    @Test
    void renewalsAddToRemainingTimeWithoutReplacingIt() {
        AccessPass current = pass(NOW.plus(Duration.ofDays(50)));
        assertThat(plan(PassRating.ADULT, 15).outcomeFor(current, NOW))
                .isEqualTo(new PlanOutcome.Available(PassChange.EXTEND, NOW.plus(Duration.ofDays(65)), false));
        assertThat(plan(PassRating.ADULT, 30).outcomeFor(current, NOW))
                .isEqualTo(new PlanOutcome.Available(PassChange.EXTEND, NOW.plus(Duration.ofDays(80)), false));
    }

    @Test
    void expiredPassesStartNowAndPermanentGrantsCannotBeChargedAgain() {
        assertThat(plan(PassRating.ADULT, 15).outcomeFor(pass(NOW), NOW))
                .isEqualTo(new PlanOutcome.Available(PassChange.GRANT, NOW.plus(Duration.ofDays(15)), false));
        assertThat(plan(PassRating.ADULT, 30).outcomeFor(pass(null), NOW))
                .isEqualTo(new PlanOutcome.Unavailable(UnavailableReason.ALREADY_PERMANENT));
    }

    @Test
    void unsupportedRatingsAndDurationsAreNeverSold() {
        for (PassPlan retired : new PassPlan[]{plan(PassRating.TEEN, 30), plan(PassRating.MATURE, 15),
                plan(PassRating.ADULT, 3), plan(PassRating.ADULT, null), plan(PassRating.ADULT, 365)}) {
            assertThat(retired.outcomeFor(null, NOW)).isEqualTo(new PlanOutcome.Unavailable(UnavailableReason.PLAN_RETIRED));
        }
    }

    @Test
    void renewalsAreBoundedAndTheExactExpiryIsExcluded() {
        assertThat(plan(PassRating.ADULT, 30).outcomeFor(pass(NOW.plus(Duration.ofDays(3620))), NOW))
                .isEqualTo(new PlanOutcome.Available(PassChange.EXTEND, NOW.plus(PassPlan.MAX_REMAINING), false));
        assertThat(plan(PassRating.ADULT, 30).outcomeFor(pass(NOW.plus(Duration.ofDays(3621))), NOW))
                .isEqualTo(new PlanOutcome.Unavailable(UnavailableReason.RENEWAL_LIMIT));
        assertThat(pass(NOW).activeAt(NOW)).isFalse();
    }

    private static PassPlan plan(PassRating rating, Integer days) {
        return new PassPlan(1, "Premium", null, rating, days, new WalletPrice(620L, null), true, 0);
    }
    private static AccessPass pass(Instant expires) {
        return new AccessPass(1, 7, PassRating.ADULT, PassMethod.ADMIN_GRANT, 1L, NOW.minus(Duration.ofDays(1)), expires, null);
    }
}
