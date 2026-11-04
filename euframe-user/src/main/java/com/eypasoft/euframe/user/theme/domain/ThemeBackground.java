package com.eypasoft.euframe.user.theme.domain;

/**
 * 整站背景：铺在侧栏、顶栏与页面后面。页面底色按 {@code showThrough} 变得半透明，让背景透出来；
 * 卡片仍是实底，字始终有足够的底色托着。
 *
 * <p>只有四种：纯色（站点底色）、两色渐变、图案（前端画好的几种，随配色着色）、图片（本站上传的）。
 * 与所选种类无关的部分不存，存下来的只有生效的那一种。</p>
 *
 * @param showThrough 背景透出多少，百分比；上限保证页面上的字始终读得清
 * @param blur        背景虚化，像素
 */
public record ThemeBackground(Style style, Pattern pattern, Gradient gradient, Image image,
                              Integer showThrough, Integer blur) {

    public static final int SHOW_THROUGH_MAX = 60;
    public static final int SHOW_THROUGH_DEFAULT = 30;
    public static final int BLUR_MAX = 24;

    public static final ThemeBackground PLAIN = new ThemeBackground(null, null, null, null, null, null);

    public ThemeBackground {
        style = style == null ? Style.PLAIN : style;
        showThrough = ThemeValues.range(showThrough, 0, SHOW_THROUGH_MAX, SHOW_THROUGH_DEFAULT,
                "theme.show_through_invalid", "背景透出程度要在 0 到 " + SHOW_THROUGH_MAX + "% 之间");
        blur = ThemeValues.range(blur, 0, BLUR_MAX, 0, "theme.blur_invalid", "背景虚化要在 0 到 " + BLUR_MAX + " 之间");
        pattern = style == Style.PATTERN
                ? ThemeValues.required(pattern, "theme.pattern_required", "请选一种图案") : null;
        gradient = style == Style.GRADIENT
                ? ThemeValues.required(gradient, "theme.gradient_required", "请设置渐变的颜色") : null;
        image = style == Style.IMAGE
                ? ThemeValues.required(image, "theme.image_required", "请上传背景图片") : null;
    }

    public enum Style { PLAIN, GRADIENT, PATTERN, IMAGE }

    /** 前端画好的图案，颜色取自配色。 */
    public enum Pattern { DOTS, GRID, DIAGONAL, WAVES, HEXAGONS, STARS, HEARTS, CLOUDS }

    /** 两色线性渐变；{@code angle} 是方向，度（0 为自下而上，顺时针）。 */
    public record Gradient(String from, String to, Integer angle) {

        public static final int ANGLE_DEFAULT = 135;

        public Gradient {
            from = ThemeValues.color(from, "theme.gradient_required", "请设置渐变的颜色");
            to = ThemeValues.color(to, "theme.gradient_required", "请设置渐变的颜色");
            angle = ThemeValues.range(angle, 0, 359, ANGLE_DEFAULT, "theme.gradient_angle_invalid", "渐变方向要在 0 到 359 度之间");
        }
    }

    /** 本站上传的一张图：铺满、完整显示或平铺，靠上、居中或靠下。 */
    public record Image(String url, Fit fit, Position position) {

        public Image {
            url = ThemeValues.image(url);
            fit = fit == null ? Fit.COVER : fit;
            position = position == null ? Position.CENTER : position;
        }
    }

    public enum Fit { COVER, CONTAIN, TILE }

    public enum Position { TOP, CENTER, BOTTOM }
}
