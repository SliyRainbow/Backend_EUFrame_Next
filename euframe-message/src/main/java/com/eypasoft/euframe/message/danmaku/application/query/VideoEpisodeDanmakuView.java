package com.eypasoft.euframe.message.danmaku.application.query;

public record VideoEpisodeDanmakuView(
        String messageId,
        String episodeId,
        String userId,
        String text,
        double time,
        String color,
        int mode
) { }
