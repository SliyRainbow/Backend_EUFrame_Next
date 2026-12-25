package com.eypasoft.euframe.content.api.danmaku;

/**
 * 视频分集弹幕创建命令；文本规范化、敏感词检测与时间轴边界校验由应用用例统一收敛。
 */
public record CreateVideoEpisodeDanmakuCommand(String text, Double time, String color, Integer mode) { }
