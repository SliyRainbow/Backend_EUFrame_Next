package com.eypasoft.euframe.recommendation.engine.domain;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.Duration;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class RecentViewPolicyTest {
    private static final Instant NOW = Instant.parse("2026-11-19T00:00:00Z");

    @Test
    void recentViewsRecoverAndPositiveInteractionsRemainEligible() {
        var penalties = RecentViewPolicy.multipliers(List.of(
                Interaction.of(1, InteractionKind.VIEW, NOW),
                Interaction.of(2, InteractionKind.VIEW, NOW.minus(Duration.ofHours(84))),
                Interaction.of(3, InteractionKind.VIEW, NOW.minus(Duration.ofDays(7))),
                Interaction.of(4, InteractionKind.LIKE, NOW),
                Interaction.of(5, InteractionKind.FAVORITE, NOW)), NOW);
        assertThat(penalties.get(1L)).isCloseTo(0.45, within(0.0001));
        assertThat(penalties.get(2L)).isCloseTo(0.725, within(0.0001));
        assertThat(penalties).doesNotContainKeys(3L, 4L, 5L);
    }

    @Test
    void aFutureTimestampCannotIncreaseThePenaltyAndRepeatedViewsUseTheMostRecent() {
        var penalties = RecentViewPolicy.multipliers(List.of(
                Interaction.of(1, InteractionKind.VIEW, NOW.minus(Duration.ofDays(4))),
                Interaction.of(1, InteractionKind.VIEW, NOW.plusSeconds(30))), NOW);
        assertThat(penalties.get(1L)).isCloseTo(0.45, within(0.0001));
    }
}
