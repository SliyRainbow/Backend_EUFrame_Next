package com.eypasoft.euframe.user.growth.domain;

/**
 * 一个等级档位。
 *
 * @param level         等级，从 1 起
 * @param minExperience 达到该等级所需的最低经验
 */
public record LevelThreshold(int level, long minExperience) {
    public LevelThreshold {
        if (level < 1) throw new IllegalArgumentException("level must be positive");
        if (minExperience < 0) throw new IllegalArgumentException("minExperience must not be negative");
    }
}
