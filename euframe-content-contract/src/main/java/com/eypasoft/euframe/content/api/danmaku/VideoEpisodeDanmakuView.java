package com.eypasoft.euframe.content.api.danmaku;

/**
 * 视频分集单条弹幕只读投影视图。
 */
public record VideoEpisodeDanmakuView(
        String messageId,
        String episodeId,
        String userId,
        String text,
        double time,
        String color,
        int mode
) { }
