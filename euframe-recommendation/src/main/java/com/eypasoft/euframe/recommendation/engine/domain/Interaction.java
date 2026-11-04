package com.eypasoft.euframe.recommendation.engine.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * 某人对某部作品的一次互动。
 *
 * @param at         最近一次发生的时刻（衰减从这里算起）
 * @param repeatDays 只对浏览有意义：在几个不同的日子里打开过；其余种类恒为 1
 */
public record Interaction(long articleId, InteractionKind kind, Instant at, int repeatDays) {
    public Interaction {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(at, "at");
        if (repeatDays < 1) throw new IllegalArgumentException("repeatDays");
    }

    public static Interaction of(long articleId, InteractionKind kind, Instant at) {
        return new Interaction(articleId, kind, at, 1);
    }
}
