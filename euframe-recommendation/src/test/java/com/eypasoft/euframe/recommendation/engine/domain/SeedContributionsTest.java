package com.eypasoft.euframe.recommendation.engine.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class SeedContributionsTest {

    @Test
    void theAnchorIsTheSeedWhoseContributionsAddUpToTheMost() {
        SeedContributions contributions = new SeedContributions();
        contributions.add(10, 1, 0.25);
        // 2 号种子有两份（共同互动一份、共同浏览一份）：单看哪一份都不如 1 号，合起来是它贡献最多
        contributions.add(10, 2, 0.2);
        contributions.add(10, 2, 0.2);

        AnchoredScore score = contributions.scores().get(10L);

        assertThat(score.score()).isCloseTo(0.65, within(1e-12));
        assertThat(score.anchorId()).isEqualTo(2L);
    }

    @Test
    void anEvenContributionGoesToTheSmallerSeedWhateverTheOrder() {
        SeedContributions forward = new SeedContributions();
        forward.add(10, 3, 0.3);
        forward.add(10, 5, 0.3);
        SeedContributions backward = new SeedContributions();
        backward.add(10, 5, 0.3);
        backward.add(10, 3, 0.3);

        assertThat(forward.scores().get(10L).anchorId()).isEqualTo(3L);
        assertThat(backward.scores().get(10L).anchorId()).isEqualTo(3L);
    }

    @Test
    void nothingThatScoresNothingIsRecalled() {
        SeedContributions contributions = new SeedContributions();
        contributions.add(10, 1, 0);
        contributions.add(11, 1, -1);
        contributions.add(12, 1, Double.NaN);
        contributions.add(13, 1, Double.POSITIVE_INFINITY);

        assertThat(contributions.scores()).isEmpty();
    }
}
