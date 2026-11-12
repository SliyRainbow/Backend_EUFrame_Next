package com.eypasoft.euframe.message.danmaku.application.command;

/** Raw author input; the use case owns text normalization and timeline validation. */
public record CreateVideoEpisodeDanmakuCommand(String text, Double time, String color, Integer mode) { }
