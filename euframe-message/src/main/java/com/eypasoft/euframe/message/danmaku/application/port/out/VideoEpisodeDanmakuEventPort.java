package com.eypasoft.euframe.message.danmaku.application.port.out;

import com.eypasoft.euframe.message.danmaku.application.query.VideoEpisodeDanmakuView;

/** Enqueues the created event in the same database transaction as its danmaku fact. */
public interface VideoEpisodeDanmakuEventPort {
    void created(long episodeId, VideoEpisodeDanmakuView view);
}
