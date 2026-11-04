package com.eypasoft.euframe.user.growth.domain;

import java.util.Comparator;
import java.util.List;

/**
 * 等级阶梯：把「多少经验对应几级」这张阈值表做成值对象。
 *
 * <p>当前每次非零经验变更仍由用例加载一次规则列表；此值对象负责纯计算，
 * 不包含缓存或数据库查询。一次操作中复用列表避免重复读取，不代表消除了查询。</p>
 *
 * <p>阈值表为空时返回 1 级。它不保证维持原等级；规则改动后的存量账户重算策略需由用例明确。</p>
 */
public record LevelLadder(List<LevelThreshold> thresholds) {

    private static final int DEFAULT_LEVEL = 1;

    public LevelLadder {
        thresholds = thresholds == null ? List.of() : thresholds.stream()
                .sorted(Comparator.comparingLong(LevelThreshold::minExperience).reversed())
                .toList();
    }

    public static LevelLadder empty() {
        return new LevelLadder(List.of());
    }

    /** 等级是经验的纯函数：取满足 {@code experience >= minExperience} 的最高一档。 */
    public int levelFor(long experience) {
        for (LevelThreshold threshold : thresholds) {
            if (experience >= threshold.minExperience()) return threshold.level();
        }
        return DEFAULT_LEVEL;
    }
}
