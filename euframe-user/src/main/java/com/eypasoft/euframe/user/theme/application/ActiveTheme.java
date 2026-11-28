package com.eypasoft.euframe.user.theme.application;

import com.eypasoft.euframe.user.theme.domain.ThemeSettings;

/**
 * 本人正在用的主题，随资料接口（{@code /api/v1/me/profile}）下发：服务端渲染首屏时就套上，不先闪一下默认的样子。
 */
public record ActiveTheme(int schemaVersion, ThemeSettings settings) {
}
