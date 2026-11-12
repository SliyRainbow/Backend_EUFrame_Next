package com.eypasoft.euframe.message.danmaku.application.port.out;

import com.eypasoft.euframe.message.danmaku.application.query.VideoEpisodeDanmakuView;

import java.util.List;
import java.util.UUID;

/** Reads bounded timeline projections and writes facts in the calling use case's transaction. */
public interface VideoEpisodeDanmakuPersistencePort {
    List<HistoryRow> history(HistoryRequest request);
    void insert(NewDanmaku danmaku);

    record HistoryCursor(long videoTimeMs, long id) { }
    record HistoryRequest(long episodeId, long fromMs, long toMs, HistoryCursor cursor, int limit) { }
    record HistoryRow(long videoTimeMs, long id, VideoEpisodeDanmakuView view) { }
    record NewDanmaku(UUID messageId, long episodeId, long userId, int videoTimeMs, String text, String color, int mode) { }
}
