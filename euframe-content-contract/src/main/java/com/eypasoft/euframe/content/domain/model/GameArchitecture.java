package com.eypasoft.euframe.content.domain.model;

/** 游戏资源文件的 CPU 架构，与 game_package 的 ck_game_package_architecture 约束一一对应；ANY 表示不区分。 */
public enum GameArchitecture {
    ANY,
    X86,
    X64,
    ARM,
    ARM64
}
