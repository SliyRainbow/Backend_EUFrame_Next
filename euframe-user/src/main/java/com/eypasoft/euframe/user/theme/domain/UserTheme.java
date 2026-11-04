package com.eypasoft.euframe.user.theme.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * 一个人的主题。每人至多一份；停用时设置留着，随时可以再用。
 *
 * @param enabled   用不用它；不用时整站是站点默认的样子
 * @param updatedAt 最后一次保存的时刻
 */
public record UserTheme(long userId, boolean enabled, ThemeSettings settings, Instant updatedAt) {

    public UserTheme {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
