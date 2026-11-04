package com.eypasoft.euframe.recommendation.engine.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ItemSimilarityTest {

    @Test
    void isTheCosineOfTheEngagementVectorsShrunkByHowManyPeopleSupportIt() {
        // 共同 4 人，两部各 8、2 人：余弦 = 4 / √16 = 1，收缩 4 / (4 + 3)
        assertThat(ItemSimilarity.of(4, 8, 2)).isCloseTo(4.0 / 7, within(1e-12));
    }

    @Test
    void oneSharedFanCannotMakeTwoObscureWorksLookIdentical() {
        // 余弦都是 1，但一个人说了算的那对只有四分之一
        assertThat(ItemSimilarity.of(1, 1, 1)).isCloseTo(0.25, within(1e-12));
        assertThat(ItemSimilarity.of(10, 10, 10)).isGreaterThan(0.75);
    }

    @Test
    void nothingSharedMeansNotSimilar() {
        assertThat(ItemSimilarity.of(0, 5, 5)).isZero();
        assertThat(ItemSimilarity.of(3, 0, 5)).isZero();
    }

    @Test
    void candidateScoresAddUpOverSeedsWeightedByHowMuchTheUserLikedEachSeed() {
        List<CoOccurrence> co = List.of(
                new CoOccurrence(1, 10, 4, 8, 2),
                new CoOccurrence(2, 10, 1, 1, 1),
                new CoOccurrence(2, 11, 1, 1, 1),
                // 不是种子的行（种子已不在画像里）不计
                new CoOccurrence(3, 12, 5, 5, 5));
        SeedContributions contributions = new SeedContributions();

        ItemSimilarity.accumulate(co, Map.of(1L, 2.0, 2L, 1.0), 1, contributions);
        Map<Long, AnchoredScore> scores = contributions.scores();

        assertThat(scores).containsOnlyKeys(10L, 11L);
        assertThat(scores.get(10L).score()).isCloseTo(2.0 * 4 / 7 + 0.25, within(1e-12));
        // 10 号主要是因为 1 号：推荐理由说「看过 1 号的人也在看」
        assertThat(scores.get(10L).anchorId()).isEqualTo(1L);
        assertThat(scores.get(11L).score()).isCloseTo(0.25, within(1e-12));
    }

    @Test
    void aWeakerSignalIsDiscountedByItsWeight() {
        SeedContributions contributions = new SeedContributions();

        ItemSimilarity.accumulate(List.of(new CoOccurrence(1, 10, 1, 1, 1)), Map.of(1L, 1.0), 0.5, contributions);

        assertThat(contributions.scores().get(10L).score()).isCloseTo(0.125, within(1e-12));
    }
}
