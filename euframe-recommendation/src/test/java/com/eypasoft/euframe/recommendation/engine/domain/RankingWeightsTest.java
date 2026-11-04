package com.eypasoft.euframe.recommendation.engine.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RankingWeightsTest {

    @Test
    void everyChannelHasItsOwnWeight() {
        RankingWeights weights = new RankingWeights(1, 2, 3, 4, 5, 6, 0, 0);

        assertThat(weights.of(RecallChannel.INTEREST)).isEqualTo(1);
        assertThat(weights.of(RecallChannel.SIMILAR)).isEqualTo(2);
        assertThat(weights.of(RecallChannel.TITLE)).isEqualTo(3);
        assertThat(weights.of(RecallChannel.FOLLOWING)).isEqualTo(4);
        assertThat(weights.of(RecallChannel.TRENDING)).isEqualTo(5);
        assertThat(weights.of(RecallChannel.FRESH)).isEqualTo(6);
    }

    @Test
    void refusesWeightsThatWouldTurnTheRankingUpsideDown() {
        assertThatThrownBy(() -> new RankingWeights(0.35, -0.1, 0, 0, 0, 0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RankingWeights(Double.NaN, 0, 0, 0, 0, 0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RankingWeights(0, 0, 0, 0, Double.POSITIVE_INFINITY, 0, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
