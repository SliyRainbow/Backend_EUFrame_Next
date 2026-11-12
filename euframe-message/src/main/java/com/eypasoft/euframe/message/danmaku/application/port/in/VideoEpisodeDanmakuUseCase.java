package com.eypasoft.euframe.message.danmaku.application.port.in;

import com.eypasoft.euframe.message.danmaku.application.command.CreateVideoEpisodeDanmakuCommand;
import com.eypasoft.euframe.message.danmaku.application.query.VideoEpisodeDanmakuPage;
import com.eypasoft.euframe.message.danmaku.application.query.VideoEpisodeDanmakuView;

public interface VideoEpisodeDanmakuUseCase {
    int DEFAULT_HISTORY_PAGE_SIZE = 200;
    int MAX_HISTORY_PAGE_SIZE = 500;

    VideoEpisodeDanmakuPage historyPage(long episodeId, String cursor, int requestedLimit);
    VideoEpisodeDanmakuPage historyWindow(long episodeId, String cursor, int requestedLimit, long fromMs, long toMs);
    VideoEpisodeDanmakuView save(long episodeId, long userId, CreateVideoEpisodeDanmakuCommand command);
}
