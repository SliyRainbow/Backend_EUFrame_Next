package com.eypasoft.euframe.content.api.danmaku;

/**
 * 视频分集实时在看人数只读查询端口，解耦内容域 HTTP 接口与底层 WebSocket/Redis 会话租约存储。
 */
public interface VideoEpisodePresencePort {
    int countWatching(long episodeId);
}
