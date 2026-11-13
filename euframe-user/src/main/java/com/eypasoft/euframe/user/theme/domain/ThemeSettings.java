package com.eypasoft.euframe.user.theme.domain;

/**
 * 当前用户的站点外观与导航布局设置。
 *
 * <p>设置仅包含经 {@link ThemeValues} 校验的结构化值，由前端生成样式。
 * 缺省字段使用默认值，非法配置返回业务错误。</p>
 *
 * @param palette 配色；空为站点默认配色
 * @param scale   界面大小，百分比
 */
public record ThemeSettings(ThemePalette palette, Corners corners, Font font, Integer scale,
                            ThemeBackground background, SidebarLayout sidebar, TopbarLayout topbar, HomeLayout home) {

    /** 文档格式的版本：字段的含义变了就加一，读到旧版本的设置要先升级。 */
    public static final int SCHEMA_VERSION = 1;

    public static final int SCALE_MIN = 90;
    public static final int SCALE_MAX = 120;
    public static final int SCALE_STEP = 5;
    public static final int SCALE_DEFAULT = 100;

    public ThemeSettings {
        corners = corners == null ? Corners.MEDIUM : corners;
        font = font == null ? Font.DEFAULT : font;
        scale = ThemeValues.steppedRange(scale, SCALE_MIN, SCALE_MAX, SCALE_STEP, SCALE_DEFAULT,
                "theme.scale_invalid", "界面大小要在 " + SCALE_MIN + "% 到 " + SCALE_MAX + "% 之间");
        background = background == null ? ThemeBackground.PLAIN : background;
        sidebar = sidebar == null ? SidebarLayout.DEFAULT : sidebar;
        topbar = topbar == null ? TopbarLayout.DEFAULT : topbar;
        home = home == null ? HomeLayout.DEFAULT : home;
    }

    /** 圆角：MEDIUM 是站点默认。 */
    public enum Corners { SQUARE, SMALL, MEDIUM, LARGE }

    /** 字体：只在本机装着的系统字体里挑，不从任何地方下载字体文件。 */
    public enum Font { DEFAULT, SYSTEM, SERIF, KAI, ROUNDED, MONO }
}
