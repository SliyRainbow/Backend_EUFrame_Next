package com.eypasoft.euframe.user.api;

/**
 * 系统商城的装扮种类。每种各占一个穿戴槽位：每人每种至多穿一件。两种都是别人看得见的外观；
 * 只给自己看的整站外观是用户自己做的主题，不在商城里卖。
 *
 * <p>取值与 {@code decoration.catalog_item.kind} 的 CHECK 一致，加一种要一起改。</p>
 */
public enum DecorationKind {

    /** 头像框：盖在头像外圈的挂件图。 */
    AVATAR_FRAME,

    /** 头衔：昵称旁的一枚文字徽章。 */
    USER_TITLE
}
