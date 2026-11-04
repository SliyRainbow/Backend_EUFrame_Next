package com.eypasoft.euframe.commerce.evaluation.domain;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EvaluationSummaryTest {

    @Test
    void derivesTotalsAndBandsFromTheStarCounts() {
        EvaluationSummary summary = new EvaluationSummary(Map.of(5, 6L, 4, 2L, 3, 1L, 1, 1L), 3, 0);

        assertThat(summary.total()).isEqualTo(10);
        assertThat(summary.countOf(EvaluationSentiment.POSITIVE)).isEqualTo(8);
        assertThat(summary.countOf(EvaluationSentiment.NEUTRAL)).isEqualTo(1);
        assertThat(summary.countOf(EvaluationSentiment.NEGATIVE)).isEqualTo(1);
        assertThat(summary.withImages()).isEqualTo(3);
    }

    @Test
    void averagesToOneDecimalWithHalfUpRounding() {
        // (5*2 + 4*1) / 3 = 4.666… → 4.7
        assertThat(new EvaluationSummary(Map.of(5, 2L, 4, 1L), 0, 0).averageScore()).isEqualByComparingTo("4.7");
    }

    @Test
    void fillsMissingStarBucketsWithZero() {
        // 存储层只交出有评价的星级；分布图要五根柱子都在，缺的按 0 画
        EvaluationSummary summary = new EvaluationSummary(Map.of(5, 3L), 0, 0);

        assertThat(summary.countByScore()).containsOnlyKeys(1, 2, 3, 4, 5);
        assertThat(summary.countByScore().get(2)).isZero();
    }

    @Test
    void countsSystemDefaultsAsFiveStarPositivesWhileReportingThemSeparately() {
        // 口径与淘宝、京东一致：默认好评计入总数与好评，同时单独给出条数
        EvaluationSummary summary = new EvaluationSummary(Map.of(5, 30L, 1, 1L), 0, 28);

        assertThat(summary.total()).isEqualTo(31);
        assertThat(summary.countOf(EvaluationSentiment.POSITIVE)).isEqualTo(30);
        assertThat(summary.systemDefaults()).isEqualTo(28);
    }

    @Test
    void refusesMoreSystemDefaultsThanFiveStarEvaluations() {
        assertThatThrownBy(() -> new EvaluationSummary(Map.of(5, 1L, 4, 3L), 0, 2))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void hasNoAverageRatherThanAZeroAverageWhenNobodyHasEvaluated() {
        // "0 分"读起来是"极差"，真实含义却是"还没人评"
        assertThat(EvaluationSummary.empty().averageScore()).isNull();
        assertThat(EvaluationSummary.empty().total()).isZero();
    }
}
