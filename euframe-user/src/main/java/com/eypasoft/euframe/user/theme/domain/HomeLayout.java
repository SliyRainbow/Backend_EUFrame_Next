package com.eypasoft.euframe.user.theme.domain;

import java.util.List;

/** 首页：顶部横幅、信息流频道，以及宽屏上瀑布流排几列。 */
public record HomeLayout(Hero hero, Feeds feeds, Integer columns) {

    public static final int COLUMNS_MIN = 3;
    public static final int COLUMNS_MAX = 6;
    public static final int COLUMNS_DEFAULT = 4;

    public static final HomeLayout DEFAULT = new HomeLayout(null, null, null);

    public HomeLayout {
        hero = hero == null ? Hero.DEFAULT : hero;
        feeds = feeds == null ? Feeds.DEFAULT : feeds;
        columns = ThemeValues.range(columns, COLUMNS_MIN, COLUMNS_MAX, COLUMNS_DEFAULT,
                "theme.columns_invalid", "每行要在 " + COLUMNS_MIN + " 到 " + COLUMNS_MAX + " 列之间");
    }

    /**
     * 顶部横幅：标准、矮一些或不要；可以换成自己上传的图、写自己的标题。
     * 图片只认本站上传的；标题与副标题只当文字显示，空则用站点默认的。
     */
    public record Hero(Display display, String image, String title, String subtitle) {

        public static final int TITLE_MAX_LENGTH = 24;
        public static final int SUBTITLE_MAX_LENGTH = 48;

        public static final Hero DEFAULT = new Hero(null, null, null, null);

        public Hero {
            display = display == null ? Display.STANDARD : display;
            image = ThemeValues.optionalImage(image);
            title = ThemeValues.optionalText(title, TITLE_MAX_LENGTH, "theme.hero_title_invalid", "横幅标题");
            subtitle = ThemeValues.optionalText(subtitle, SUBTITLE_MAX_LENGTH, "theme.hero_subtitle_invalid", "横幅副标题");
        }
    }

    public enum Display { STANDARD, COMPACT, HIDDEN }

    /**
     * 信息流频道（推荐、最新、关注……）的先后与显隐，以及进首页先看哪个，都用前端的小写标识表示；
     * 认不得的、全藏起来的，前端回落到站点默认。
     */
    public record Feeds(List<String> order, List<String> hidden, String initial) {

        public static final int MAX_ENTRIES = 8;

        public static final Feeds DEFAULT = new Feeds(null, null, null);

        public Feeds {
            order = ThemeValues.layoutKeys(order, MAX_ENTRIES);
            hidden = ThemeValues.layoutKeys(hidden, MAX_ENTRIES);
            initial = ThemeValues.optionalLayoutKey(initial);
        }
    }
}
