package com.eypasoft.euframe.recommendation.engine.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class SignalWeightsTest {
    private static final Instant NOW = Instant.parse("2026-09-25T00:00:00Z");

    @Test
    void strongerActionsWeighMore() {
        assertThat(weight(InteractionKind.VIEW, 0)).isEqualTo(1.0);
        assertThat(weight(InteractionKind.COMMENT, 0)).isEqualTo(3.0);
        assertThat(weight(InteractionKind.LIKE, 0)).isEqualTo(3.0);
        assertThat(weight(InteractionKind.FAVORITE, 0)).isEqualTo(5.0);
    }

    @Test
    void comingBackOnMoreDaysAddsUpButNeverOutweighsALike() {
        assertThat(SignalWeights.of(new Interaction(1, InteractionKind.VIEW, NOW, 2), NOW)).isEqualTo(1.5);
        // 打开 5 天和打开 50 天一样封顶在 3，不超过一次点赞
        assertThat(SignalWeights.of(new Interaction(1, InteractionKind.VIEW, NOW, 5), NOW)).isEqualTo(3.0);
        assertThat(SignalWeights.of(new Interaction(1, InteractionKind.VIEW, NOW, 50), NOW)).isEqualTo(3.0);
    }

    @Test
    void interestHalvesEverySixtyDays() {
        assertThat(weight(InteractionKind.LIKE, 60)).isCloseTo(1.5, within(1e-9));
        assertThat(weight(InteractionKind.LIKE, 120)).isCloseTo(0.75, within(1e-9));
    }

    @Test
    void aTimestampFromTheFutureCountsAsJustNow() {
        assertThat(SignalWeights.of(Interaction.of(1, InteractionKind.LIKE, NOW.plusSeconds(3600)), NOW)).isEqualTo(3.0);
    }

    private static double weight(InteractionKind kind, int daysAgo) {
        return SignalWeights.of(Interaction.of(1, kind, NOW.minusSeconds(daysAgo * 86_400L)), NOW);
    }
}
