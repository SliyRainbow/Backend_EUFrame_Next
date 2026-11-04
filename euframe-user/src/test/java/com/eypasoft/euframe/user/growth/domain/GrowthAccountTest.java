package com.eypasoft.euframe.user.growth.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 成长账户的不变量：等级恒等于「经验在阶梯上的档位」。
 *
 * <p>重构前这条规则靠连着写两个 setter 维持，只要有一条改经验的路径忘了重算等级就会永久漂移，
 * 而且没有任何测试覆盖。现在等级不能被单独设置，漂移在类型层面就不可能发生。</p>
 */
class GrowthAccountTest {

    private static final LevelLadder LADDER = new LevelLadder(List.of(
            new LevelThreshold(1, 0),
            new LevelThreshold(2, 100),
            new LevelThreshold(3, 500)
    ));

    @Test
    void levelIsDerivedFromExperience() {
        assertThat(GrowthAccount.of(0, LADDER).level()).isEqualTo(1);
        assertThat(GrowthAccount.of(99, LADDER).level()).isEqualTo(1);
        assertThat(GrowthAccount.of(100, LADDER).level()).isEqualTo(2);
        assertThat(GrowthAccount.of(499, LADDER).level()).isEqualTo(2);
        assertThat(GrowthAccount.of(500, LADDER).level()).isEqualTo(3);
        assertThat(GrowthAccount.of(Long.MAX_VALUE, LADDER).level()).isEqualTo(3);
    }

    @Test
    void gainingExperienceRecomputesTheLevel() {
        GrowthMovement movement = GrowthAccount.of(90, LADDER).gain(20, LADDER);

        assertThat(movement.before()).isEqualTo(90);
        assertThat(movement.delta()).isEqualTo(20);
        assertThat(movement.after()).isEqualTo(110);
        assertThat(movement.result().level()).isEqualTo(2);
        assertThat(movement.leveledUp(1)).isTrue();
    }

    @Test
    void stayingInsideTheSameBandIsNotALevelUp() {
        GrowthMovement movement = GrowthAccount.of(100, LADDER).gain(10, LADDER);

        assertThat(movement.result().level()).isEqualTo(2);
        assertThat(movement.leveledUp(2)).isFalse();
    }

    @Test
    void deductingExperienceCanLowerTheLevel() {
        GrowthMovement movement = GrowthAccount.of(120, LADDER).gain(-30, LADDER);

        assertThat(movement.after()).isEqualTo(90);
        assertThat(movement.result().level()).isEqualTo(1);
    }

    @Test
    void experienceCannotGoNegative() {
        assertThatThrownBy(() -> GrowthAccount.of(10, LADDER).gain(-11, LADDER))
                .isInstanceOf(BusinessException.class)
                .satisfies(error -> assertThat(((BusinessException) error).getMessageKey())
                        .isEqualTo("growth.experience_negative"));
    }

    /** 重建聚合会顺带修正历史遗留的漂移数据：存的等级不对也会按经验重算。 */
    @Test
    void rebuildingAnAccountCorrectsDriftedLevels() {
        assertThat(GrowthAccount.of(600, LADDER).level()).isEqualTo(3);
    }

    @Test
    void movementAlwaysBalances() {
        GrowthMovement movement = GrowthAccount.of(250, LADDER).gain(300, LADDER);

        assertThat(movement.before() + movement.delta()).isEqualTo(movement.after());
    }

    @Test
    void anEmptyLadderKeepsEveryoneAtLevelOneInsteadOfFailing() {
        LevelLadder empty = LevelLadder.empty();

        assertThat(GrowthAccount.of(999_999, empty).level()).isEqualTo(1);
    }

    @Test
    void thresholdsAreSortedRegardlessOfInputOrder() {
        LevelLadder unordered = new LevelLadder(List.of(
                new LevelThreshold(3, 500),
                new LevelThreshold(1, 0),
                new LevelThreshold(2, 100)
        ));

        assertThat(unordered.levelFor(150)).isEqualTo(2);
        assertThat(unordered.levelFor(500)).isEqualTo(3);
    }

    @Test
    void openingAccountStartsAtZeroExperience() {
        GrowthAccount opening = GrowthAccount.opening(LADDER);

        assertThat(opening.experience()).isZero();
        assertThat(opening.level()).isEqualTo(1);
    }
}
