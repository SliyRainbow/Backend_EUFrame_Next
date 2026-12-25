package com.eypasoft.euframe.content.danmaku.application.port.out;

import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeDanmakuView;

import java.util.List;
import java.util.UUID;

/**
 * 视频分集弹幕数据库持久化端口：读取受限时间窗口投影，并在上层业务事务内写入弹幕记录。
 */
public interface VideoEpisodeDanmakuPersistencePort {
    List<HistoryRow> history(HistoryRequest request);
    void insert(NewDanmaku danmaku);

    record HistoryCursor(long videoTimeMs, long id) { }
    record HistoryRequest(long episodeId, long fromMs, long toMs, HistoryCursor cursor, int limit) { }
    record HistoryRow(long videoTimeMs, long id, VideoEpisodeDanmakuView view) { }
    record NewDanmaku(UUID messageId, long episodeId, long userId, int videoTimeMs, String text, String color, int mode) { }
}
