package com.eypasoft.euframe.message.danmaku.adapter.in.web.dto;

public record VideoEpisodeDanmakuView(
        String messageId,
        String episodeId,
        String userId,
        String text,
        double time,
        String color,
        int mode
) { }
