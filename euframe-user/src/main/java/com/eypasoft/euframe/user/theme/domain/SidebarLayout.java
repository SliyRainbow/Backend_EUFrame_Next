package com.eypasoft.euframe.user.theme.domain;

import java.util.List;

/**
 * 侧栏：入口的先后与显隐、进站时收不收起，以及自己加的快捷入口。
 *
 * <p>入口用前端的小写标识表示（如 {@code video}、{@code discussions}）。没写进 {@code order} 的入口按站点默认的
 * 先后排在后面，所以站点以后加了新入口，旧主题里也会出现；只有写进 {@code hidden} 的才藏起来。</p>
 */
public record SidebarLayout(List<String> order, List<String> hidden, Boolean collapsed, List<Shortcut> shortcuts) {

    public static final int MAX_ENTRIES = 32;
    public static final int MAX_SHORTCUTS = 8;

    public static final SidebarLayout DEFAULT = new SidebarLayout(null, null, null, null);

    public SidebarLayout {
        order = ThemeValues.layoutKeys(order, MAX_ENTRIES);
        hidden = ThemeValues.layoutKeys(hidden, MAX_ENTRIES);
        collapsed = Boolean.TRUE.equals(collapsed);
        if (shortcuts == null) {
            shortcuts = List.of();
        } else {
            if (shortcuts.size() > MAX_SHORTCUTS) {
                throw ThemeValues.invalid("theme.shortcut_too_many", "快捷入口最多 " + MAX_SHORTCUTS + " 个");
            }
            for (Shortcut shortcut : shortcuts) ThemeValues.required(shortcut, "theme.shortcut_invalid", "快捷入口不完整");
            shortcuts = List.copyOf(shortcuts);
        }
    }

    /**
     * 快捷入口：自己起名字、指向站内的一个页面（常去的版块、关注的作者、一次搜索……）。
     * 只能是站内路径；名字只当文字显示；图标是前端图标表里的标识，认不得的用默认图标。
     */
    public record Shortcut(String label, String path, String icon) {

        public static final int LABEL_MAX_LENGTH = 12;

        public Shortcut {
            label = ThemeValues.text(label, LABEL_MAX_LENGTH, "theme.shortcut_label_invalid", "快捷入口的名字");
            path = ThemeValues.internalPath(path);
            icon = ThemeValues.optionalLayoutKey(icon);
        }
    }
}
