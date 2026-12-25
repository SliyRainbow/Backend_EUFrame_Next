package com.eypasoft.euframe.content.api.danmaku;

/**
 * 视频分集弹幕入站业务用例契约。
 */
public interface VideoEpisodeDanmakuUseCase {
    int DEFAULT_HISTORY_PAGE_SIZE = 200;
    int MAX_HISTORY_PAGE_SIZE = 500;

    VideoEpisodeDanmakuPage historyPage(long episodeId, String cursor, int requestedLimit);
    VideoEpisodeDanmakuPage historyWindow(long episodeId, String cursor, int requestedLimit, long fromMs, long toMs);
    VideoEpisodeDanmakuView save(long episodeId, long userId, CreateVideoEpisodeDanmakuCommand command);
}
