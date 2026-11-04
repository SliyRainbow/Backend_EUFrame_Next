package com.eypasoft.euframe.user.theme.domain;

import java.util.List;

/** 顶栏：藏起哪些快捷按钮（签到、购物车、通知、投稿），用前端的小写标识表示。 */
public record TopbarLayout(List<String> hidden) {

    public static final int MAX_ENTRIES = 16;

    public static final TopbarLayout DEFAULT = new TopbarLayout(null);

    public TopbarLayout {
        hidden = ThemeValues.layoutKeys(hidden, MAX_ENTRIES);
    }
}
