package com.eypasoft.euframe.user.growth.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 成长账户聚合。
 *
 * <p>核心不变量：<b>等级是经验的函数，二者必须同步变化</b>。之前靠连着写两个 setter
 * （{@code setExperience} 然后 {@code setLevel}）维持——任何人漏掉第二句、或者以后新增一条
 * 改经验的路径忘了重算，等级就会和经验永久漂移，而且没有任何测试会发现。</p>
 *
 * <p>{@link #of} 与 {@link #gain} 按给定阶梯推导等级。public record 构造器仍可接收
 * 独立的等级值，数据库实体也有 setter；因此它不是全系统经验/等级一致性的强制证明。</p>
 */
public record GrowthAccount(long experience, int level) {

    public GrowthAccount {
        if (experience < 0) {
            throw new BusinessException(400, "growth.experience_negative", "经验值不能小于 0");
        }
        if (level < 1) throw new IllegalArgumentException("level must be positive");
    }

    /** 新账户：零经验，等级按阶梯推导（阶梯可能把 0 经验也定义成 1 级以上）。 */
    public static GrowthAccount opening(LevelLadder ladder) {
        return new GrowthAccount(0L, ladder.levelFor(0L));
    }

    /** 按已存经验重建聚合，等级同样重新推导，从而修正历史遗留的漂移数据。 */
    public static GrowthAccount of(long experience, LevelLadder ladder) {
        return new GrowthAccount(experience, ladder.levelFor(experience));
    }

    /**
     * 增减经验。
     *
     * @param delta  可为负（管理员扣减）；结果为负时拒绝
     * @param ladder 当前等级阶梯，等级由它推导而不是由调用方指定
     */
    public GrowthMovement gain(long delta, LevelLadder ladder) {
        long after = Math.addExact(experience, delta);
        if (after < 0) {
            throw new BusinessException(400, "growth.experience_negative", "经验值不能小于 0");
        }
        return new GrowthMovement(experience, delta, new GrowthAccount(after, ladder.levelFor(after)));
    }
}
