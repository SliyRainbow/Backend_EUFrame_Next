package com.eypasoft.euframe.message.danmaku.application;

public interface VideoEpisodeAccessGuard {
    boolean canAccess(Long userId, Long episodeId);
}
