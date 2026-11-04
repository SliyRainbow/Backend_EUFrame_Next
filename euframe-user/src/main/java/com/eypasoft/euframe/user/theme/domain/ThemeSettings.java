package com.eypasoft.euframe.user.theme.domain;

/**
 * 用户自己做的主题：整站的外观，加上自己的侧栏、顶栏与首页布局。只对本人生效，别人看到的仍是站点默认。
 *
 * <p>主题只由选项与有界的数值组成，没有任何代码：颜色、图片、文字、布局条目各有各的口径
 * （见 {@link ThemeValues}），样式表由前端按这些值生成——用户写不进一个字符的 CSS、HTML 或脚本，
 * 也引不进外站的图片与字体。</p>
 *
 * <p>整份设置是一个文档。缺省的部分取默认值：导入旧文件、前端只改了一部分都不会出错；
 * 构造即校验，非法值抛 400。</p>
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
