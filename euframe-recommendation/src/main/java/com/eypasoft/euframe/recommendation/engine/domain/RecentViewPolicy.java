package com.eypasoft.euframe.recommendation.engine.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * 近期浏览的排序冷却规则。浏览不等于完成消费，作品始终保留在候选中。
 * 冷却只影响七天内的浏览，随时间线性恢复；同一作品取最近浏览产生的权重。
 */
public final class RecentViewPolicy {
    static final Duration COOLDOWN = Duration.ofDays(7);
    static final double MAX_REDUCTION = 0.55;

    private RecentViewPolicy() { }

    public static Map<Long, Double> multipliers(Collection<Interaction> interactions, Instant now) {
        Map<Long, Double> result = new HashMap<>();
        for (Interaction interaction : interactions) {
            if (interaction.kind() != InteractionKind.VIEW) continue;
            long age = Math.max(0, Duration.between(interaction.at(), now).toSeconds());
            if (age >= COOLDOWN.toSeconds()) continue;
            double multiplier = 1 - MAX_REDUCTION * (1 - (double) age / COOLDOWN.toSeconds());
            result.merge(interaction.articleId(), multiplier, Math::min);
        }
        return Map.copyOf(result);
    }
}
