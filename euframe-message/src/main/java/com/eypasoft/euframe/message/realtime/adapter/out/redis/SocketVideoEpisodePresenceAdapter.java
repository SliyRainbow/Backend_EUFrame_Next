package com.eypasoft.euframe.message.realtime.adapter.out.redis;

import com.eypasoft.euframe.content.api.danmaku.VideoEpisodePresencePort;
import com.eypasoft.euframe.message.realtime.application.SocketStatsService;
import org.springframework.stereotype.Component;

/**
 * 视频分集实时在看人数出站适配器：从 WebSocket/Redis 会话统计服务读取指定分集房间人数。
 */
@Component
public class SocketVideoEpisodePresenceAdapter implements VideoEpisodePresencePort {
    private static final String ROOM_PREFIX = "episode:";

    private final SocketStatsService stats;

    public SocketVideoEpisodePresenceAdapter(SocketStatsService stats) {
        this.stats = stats;
    }

    @Override
    public int countWatching(long episodeId) {
        return stats.getOnlineCount(ROOM_PREFIX + episodeId);
    }
}
