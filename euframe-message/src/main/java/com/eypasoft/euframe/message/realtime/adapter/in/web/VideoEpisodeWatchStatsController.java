package com.eypasoft.euframe.message.realtime.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.message.danmaku.application.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.message.realtime.application.SocketStatsService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/content/video-episodes")
public class VideoEpisodeWatchStatsController {
    private static final String ROOM_PREFIX = "episode:";

    private final SocketStatsService stats;
    private final VideoEpisodeAccessGuard access;

    public VideoEpisodeWatchStatsController(SocketStatsService stats, VideoEpisodeAccessGuard access) {
        this.stats = stats;
        this.access = access;
    }

    @GetMapping("/{episodeId}/watching")
    public Result<WatchingView> watching(
            @PathVariable long episodeId,
            @AuthenticationPrincipal AuthenticatedUser viewer
    ) {
        // 端点 permitAll，但分级判定要认登录身份：早前写死 null 使通行证用户被当访客拒绝。
        if (!access.canAccess(viewer == null ? null : viewer.getId(), episodeId)) {
            throw new BusinessException(404, "Video episode does not exist or is not accessible");
        }
        return Result.success(new WatchingView(stats.getOnlineCount(ROOM_PREFIX + episodeId)));
    }

    public record WatchingView(int watching) { }
}
