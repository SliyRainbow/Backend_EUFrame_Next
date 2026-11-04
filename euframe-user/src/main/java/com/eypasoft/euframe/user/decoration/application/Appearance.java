package com.eypasoft.euframe.user.decoration.application;

import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.DecorationLook;

import java.util.Collection;

/** 一个人此刻的装扮：头像框、头衔，没穿的为空。谁看都一样。 */
public record Appearance(AvatarFrame avatarFrame, Title title) {

    public static final Appearance NONE = new Appearance(null, null);

    public record AvatarFrame(long itemId, String name, String imageUrl) { }

    public record Title(long itemId, String name, String text, String color) { }

    /** 由穿着的装扮拼出来；每种至多一件（穿戴表的主键保证）。 */
    static Appearance of(Collection<CatalogItem> worn) {
        AvatarFrame avatarFrame = null;
        Title title = null;
        for (CatalogItem item : worn) {
            switch (item.look()) {
                case DecorationLook.AvatarFrame look -> avatarFrame = new AvatarFrame(item.id(), item.name(), look.imageUrl());
                case DecorationLook.Title look -> title = new Title(item.id(), item.name(), look.text(), look.color());
            }
        }
        return new Appearance(avatarFrame, title);
    }

    public boolean isEmpty() {
        return avatarFrame == null && title == null;
    }
}
