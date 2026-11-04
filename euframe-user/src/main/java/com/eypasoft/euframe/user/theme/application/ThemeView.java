package com.eypasoft.euframe.user.theme.application;

import com.eypasoft.euframe.user.theme.domain.ThemeSettings;
import com.eypasoft.euframe.user.theme.domain.UserTheme;

import java.time.Instant;

/**
 * 主题编辑页拿到的自己的主题：用没用着都给（停用的也能接着改）。
 *
 * @param schemaVersion 设置文档的格式版本，导出的文件也带着它
 */
public record ThemeView(boolean enabled, int schemaVersion, ThemeSettings settings, Instant updatedAt) {

    static ThemeView of(UserTheme theme) {
        return new ThemeView(theme.enabled(), ThemeSettings.SCHEMA_VERSION, theme.settings(), theme.updatedAt());
    }
}
