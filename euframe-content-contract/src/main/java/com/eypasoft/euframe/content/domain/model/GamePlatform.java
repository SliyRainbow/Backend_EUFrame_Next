package com.eypasoft.euframe.content.domain.model;

/** 游戏资源的目标平台，与 game_package / game_download_link 的 platform 约束一一对应。 */
public enum GamePlatform {
    WINDOWS,
    MACOS,
    LINUX,
    ANDROID,
    IOS,
    WEB,
    OTHER
}
